package tv.zumros.app.core.account

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import okhttp3.HttpUrl
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.remote.ApiClient
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.core.remote.DeviceInfo
import tv.zumros.app.core.remote.HistoryEntry
import tv.zumros.app.core.remote.PairingClaim
import tv.zumros.app.core.remote.Pbkdf2
import tv.zumros.app.core.remote.RemoteDoc
import tv.zumros.app.core.remote.SignedIn
import tv.zumros.app.core.remote.SigninCode
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.LineupDoc
import tv.zumros.app.core.sync.SettingsDoc
import tv.zumros.app.core.sync.SyncState
import tv.zumros.app.core.sync.SyncStateStore

enum class SignInError { NO_SERVER, INVALID_CREDENTIALS, ACCOUNT_DISABLED, RATE_LIMITED, NETWORK, SERVER }

sealed interface SignInResult {
    data class SignedIn(val account: Account) : SignInResult
    data class Failed(val error: SignInError, val retryAfterSeconds: Long? = null) : SignInResult
}

/**
 * A pairing this device opened: [code] is shown on the TV for the administrator to type in the
 * panel. [secret] proves the claim is this device's; it is kept only in memory, never stored.
 */
class PairingTicket(val id: String, val code: String, val intervalSeconds: Int, val secret: ByteArray) {
    override fun toString(): String = "PairingTicket(id=$id, code=<redacted>, interval=$intervalSeconds)"
}

sealed interface PairingStart {
    data class Started(val ticket: PairingTicket) : PairingStart
    data class Failed(val error: SignInError, val retryAfterSeconds: Long? = null) : PairingStart
}

sealed interface PairingCheck {
    data object Pending : PairingCheck
    data class SignedIn(val account: Account) : PairingCheck

    /** The code expired or was closed: a new pairing is needed. */
    data object Expired : PairingCheck
    data class Failed(val error: SignInError, val retryAfterSeconds: Long? = null) : PairingCheck
}

sealed interface CatalogRefresh {
    data class Changed(val account: Account) : CatalogRefresh
    data object Unchanged : CatalogRefresh

    /** The server no longer accepts this device. Everything secret has been deleted. */
    data object SignedOut : CatalogRefresh
    data object Failed : CatalogRefresh
}

sealed interface DocSync<out T> {
    /** [value] is the merged state, which may or may not differ from what the device had. */
    data class Synced<T>(val value: T) : DocSync<T>
    data object SignedOut : DocSync<Nothing>
    data object Failed : DocSync<Nothing>
}

/** The account as the app's screens use it; [AccountRepository] in the app, fakes in tests. */
interface AccountService {
    /** The server address this build is made for, if any; otherwise the user types one. */
    val defaultServer: String?

    /** The saved account, without any network request. */
    suspend fun restore(): Account?
    suspend fun signIn(server: String, username: String, password: String): SignInResult
    suspend fun signInWithCode(server: String, code: String): SignInResult

    /** Opens a pairing: the administrator approves its code in the panel (`docs/api.md`, pairing). */
    suspend fun startPairing(server: String): PairingStart

    /** Asks once whether [ticket] was approved; when it was, signs in like [signIn]. */
    suspend fun checkPairing(server: String, ticket: PairingTicket): PairingCheck

    /** Forgets the account and every secret on this device; tells the server when [remote]. */
    suspend fun signOut(remote: Boolean)
    suspend fun refreshCatalog(): CatalogRefresh
    suspend fun setSourceLocal(sourceId: String, local: SourceLocal)
    suspend fun createSigninCode(): ApiResult<SigninCode>

    /** Server time as this device estimates it: the clock synced edits are stamped with. */
    fun serverNow(): Long

    /** Records the lineup edits on this device for the next sync, without the network. */
    suspend fun recordLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver)

    /** Pushes and pulls [sourceId]'s lineup; the result is the merged lineup for [prefs]. */
    suspend fun syncLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver): DocSync<LineupPrefs>
    suspend fun syncSettings(update: (SettingsDoc) -> SettingsDoc): DocSync<SettingsDoc>
    fun report(event: DeviceEvent)
    fun recordWatched(entry: HistoryEntry)

    /** Sends queued reports and history; best effort. False if the server has signed this device out. */
    suspend fun flush(): Boolean
}

/**
 * Sign-in, the catalog and synced documents, over [ApiClient]. The account (token, catalog with
 * source credentials) lives only in [store]; synced documents, which hold no secret, in [sync].
 * Any `401` signs the device out at once: the token, the catalog and all sync state go.
 */
class AccountRepository(
    private val api: ApiClient,
    private val store: AccountStore,
    private val sync: SyncStateStore,
    private val device: () -> DeviceInfo,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
    private val cpu: CoroutineDispatcher,
    override val defaultServer: String?,
    private val onSignedOut: suspend () -> Unit = {},
    private val random: SecureRandom = SecureRandom(),
) : AccountService {

    @Volatile
    private var account: Account? = null
    private val writes = Mutex()
    private val documents = Mutex()
    private val events = ArrayDeque<DeviceEvent>()
    private val history = ArrayDeque<HistoryEntry>()

    fun currentToken(): String? = account?.token

    override suspend fun restore(): Account? {
        account?.let { return it }
        return when (val stored = store.load()) {
            is StoredAccountState.Available -> stored.account.also { account = it }
            StoredAccountState.Unreadable -> {
                wipe()
                null
            }
            StoredAccountState.None -> null
        }
    }

    override suspend fun signIn(server: String, username: String, password: String): SignInResult {
        val root = api.apiRoot(server) ?: return SignInResult.Failed(SignInError.NO_SERVER)
        val kdf = when (val result = api.prelogin(root, username.trim().lowercase())) {
            is ApiResult.Ok -> result.value
            else -> return failure(result)
        }
        if (kdf.iterations !in MIN_ITERATIONS..MAX_ITERATIONS) return SignInResult.Failed(SignInError.SERVER)
        val authKey = withContext(cpu) {
            val bytes = password.toByteArray(Charsets.UTF_8)
            try {
                Pbkdf2.sha256(bytes, kdf.salt, kdf.iterations)
            } finally {
                bytes.fill(0)
            }
        }
        val result = try {
            api.login(root, username.trim().lowercase(), authKey, device())
        } finally {
            authKey.fill(0)
        }
        return completeSignIn(server, root, result)
    }

    override suspend fun signInWithCode(server: String, code: String): SignInResult {
        val root = api.apiRoot(server) ?: return SignInResult.Failed(SignInError.NO_SERVER)
        val normalized = code.uppercase().filter { it.isLetterOrDigit() }
        if (normalized.length != CODE_LENGTH) return SignInResult.Failed(SignInError.INVALID_CREDENTIALS)
        return completeSignIn(server, root, api.codeLogin(root, normalized, device()))
    }

    override suspend fun startPairing(server: String): PairingStart {
        val root = api.apiRoot(server) ?: return PairingStart.Failed(SignInError.NO_SERVER)
        val secret = ByteArray(PAIRING_SECRET_BYTES).also(random::nextBytes)
        return when (val result = api.startPairing(root, secret, device())) {
            is ApiResult.Ok -> {
                val code = result.value
                PairingStart.Started(PairingTicket(code.id, code.code, code.intervalSeconds, secret))
            }
            else -> {
                secret.fill(0)
                failure(result).let { PairingStart.Failed(it.error, it.retryAfterSeconds) }
            }
        }
    }

    override suspend fun checkPairing(server: String, ticket: PairingTicket): PairingCheck {
        val root = api.apiRoot(server) ?: return PairingCheck.Failed(SignInError.NO_SERVER)
        return when (val result = api.claimPairing(root, ticket.id, ticket.secret)) {
            is ApiResult.Ok -> when (val claim = result.value) {
                PairingClaim.Pending -> PairingCheck.Pending
                is PairingClaim.Approved -> when (val signedIn = completeSignIn(server, root, ApiResult.Ok(claim.signedIn))) {
                    is SignInResult.SignedIn -> PairingCheck.SignedIn(signedIn.account)
                    is SignInResult.Failed -> PairingCheck.Failed(signedIn.error, signedIn.retryAfterSeconds)
                }
            }
            else -> {
                val error = (result as? ApiResult.Failed)?.error
                if (error is ApiError.Rejected && error.status == HTTP_GONE) {
                    PairingCheck.Expired
                } else {
                    failure(result).let { PairingCheck.Failed(it.error, it.retryAfterSeconds) }
                }
            }
        }
    }

    private suspend fun completeSignIn(server: String, root: HttpUrl, result: ApiResult<SignedIn>): SignInResult {
        val signedIn = (result as? ApiResult.Ok)?.value ?: return failure(result)
        // Whatever an earlier account left behind belongs to someone else's session.
        wipe()
        var next = Account(
            server = root.toString().removeSuffix("/").removeSuffix("/api/v1").ifEmpty { server },
            token = signedIn.token,
            user = signedIn.session.user,
            deviceId = signedIn.session.deviceId,
            clockOffsetMs = signedIn.session.serverTime - clock(),
        )
        account = next
        when (val catalog = api.catalog(root, etag = null)) {
            is ApiResult.Ok -> next = next.copy(catalog = catalog.value)
            else -> Unit
        }
        writes.withLock {
            account = next
            store.save(next)
        }
        return SignInResult.SignedIn(next)
    }

    private fun failure(result: ApiResult<*>): SignInResult.Failed {
        val error = (result as? ApiResult.Failed)?.error
        return when (error) {
            ApiError.InvalidCredentials, ApiError.NotFound -> SignInResult.Failed(SignInError.INVALID_CREDENTIALS)
            ApiError.AccountDisabled -> SignInResult.Failed(SignInError.ACCOUNT_DISABLED)
            is ApiError.RateLimited -> SignInResult.Failed(SignInError.RATE_LIMITED, error.retryAfterSeconds)
            ApiError.Network -> SignInResult.Failed(SignInError.NETWORK)
            ApiError.NoServer -> SignInResult.Failed(SignInError.NO_SERVER)
            else -> SignInResult.Failed(SignInError.SERVER)
        }
    }

    override suspend fun signOut(remote: Boolean) {
        val current = account
        if (remote && current != null) api.apiRoot(current.server)?.let { api.logout(it) }
        wipe()
    }

    private suspend fun wipe() {
        writes.withLock {
            account = null
            store.clear()
            withContext(io) { sync.clear() }
            synchronized(events) { events.clear() }
            synchronized(history) { history.clear() }
        }
        onSignedOut()
    }

    /** A `401`: the server has signed this device out. */
    private suspend fun signedOut() {
        wipe()
    }

    override suspend fun refreshCatalog(): CatalogRefresh {
        val current = account ?: return CatalogRefresh.SignedOut
        val root = api.apiRoot(current.server) ?: return CatalogRefresh.Failed
        return when (val result = api.catalog(root, current.catalog?.etag)) {
            ApiResult.NotModified -> CatalogRefresh.Unchanged
            is ApiResult.Ok -> {
                val catalog = result.value
                val ids = catalog.sources.mapTo(HashSet()) { it.id }
                val updated = writes.withLock {
                    val latest = account ?: return CatalogRefresh.SignedOut
                    latest.copy(catalog = catalog, local = latest.local.filterKeys { it in ids }).also {
                        account = it
                        store.save(it)
                    }
                }
                CatalogRefresh.Changed(updated)
            }
            is ApiResult.Failed -> if (result.error == ApiError.Unauthorized) {
                signedOut()
                CatalogRefresh.SignedOut
            } else {
                CatalogRefresh.Failed
            }
        }
    }

    override suspend fun setSourceLocal(sourceId: String, local: SourceLocal) {
        writes.withLock {
            val latest = account ?: return
            if (latest.local[sourceId] == local) return
            val updated = latest.copy(local = latest.local + (sourceId to local))
            account = updated
            store.save(updated)
        }
    }

    override suspend fun createSigninCode(): ApiResult<SigninCode> = asAccount { root, _ -> api.createSigninCode(root) }

    /**
     * Asks the signed-in account's server through [call], which gets the API's address and the
     * account's own id. An answer that this device is signed out signs it out here too.
     */
    suspend fun <T> asAccount(call: suspend (root: HttpUrl, userId: String) -> ApiResult<T>): ApiResult<T> {
        val current = account ?: return ApiResult.Failed(ApiError.Unauthorized)
        val root = api.apiRoot(current.server) ?: return ApiResult.Failed(ApiError.NoServer)
        return call(root, current.user.id).also { if ((it as? ApiResult.Failed)?.error == ApiError.Unauthorized) signedOut() }
    }

    /** The address of the signed-in account's API, for a connection that stays open. */
    fun currentRoot(): HttpUrl? = account?.let { api.apiRoot(it.server) }

    override fun serverNow(): Long = clock() + (account?.clockOffsetMs ?: 0)

    // --- Synced documents ---

    override suspend fun recordLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver) {
        if (account == null) return
        documents.withLock {
            withContext(io) {
                val name = lineupName(sourceId)
                val state = sync.load(name)
                val doc = state?.doc?.let(LineupDoc::fromJson) ?: LineupDoc()
                val recorded = withContext(cpu) { doc.record(prefs, resolver, serverNow()) }
                if (recorded != doc || state == null) sync.save(name, SyncState(state?.rev, dirty = true, doc = recorded.toJson()))
            }
        }
    }

    override suspend fun syncLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver): DocSync<LineupPrefs> {
        val result = syncDocument(
            name = lineupName(sourceId),
            path = "me/lineups/$sourceId",
            empty = LineupDoc(),
            parse = LineupDoc::fromJson,
            toJson = LineupDoc::toJson,
            merge = LineupDoc::merge,
            update = { doc -> doc.record(prefs, resolver, serverNow()) },
        )
        return when (result) {
            is DocSync.Synced -> DocSync.Synced(withContext(cpu) { result.value.toPrefs(prefs, resolver) })
            DocSync.SignedOut -> DocSync.SignedOut
            DocSync.Failed -> DocSync.Failed
        }
    }

    override suspend fun syncSettings(update: (SettingsDoc) -> SettingsDoc): DocSync<SettingsDoc> = syncDocument(
        name = SETTINGS,
        path = "me/settings",
        empty = SettingsDoc(),
        parse = SettingsDoc::fromJson,
        toJson = SettingsDoc::toJson,
        merge = SettingsDoc::merge,
        update = update,
    )

    /**
     * Records [update] locally, then brings the server and this device to the same merged
     * document: pull, merge, push if the server lacks anything, and on a lost race merge the
     * winner and push again. A document in a newer schema is never overwritten.
     */
    private suspend fun <D> syncDocument(
        name: String,
        path: String,
        empty: D,
        parse: (Map<String, Any?>) -> D?,
        toJson: (D) -> Map<String, Any?>,
        merge: (D, D) -> D,
        update: (D) -> D,
    ): DocSync<D> = documents.withLock {
        val current = account ?: return DocSync.SignedOut
        val root = api.apiRoot(current.server) ?: return DocSync.Failed
        val state = withContext(io) { sync.load(name) }
        val stored = state?.doc?.let(parse) ?: empty
        var local = withContext(cpu) { update(stored) }
        var rev = state?.rev
        var dirty = (state?.dirty ?: false) || local != stored
        var failed = false

        when (val pulled = api.getDocument(root, path, rev)) {
            is ApiResult.Ok -> {
                val remote = parse(pulled.value.body) ?: return DocSync.Failed
                local = withContext(cpu) { merge(local, remote) }
                rev = pulled.value.rev
                dirty = local != remote
            }
            ApiResult.NotModified -> Unit
            is ApiResult.Failed -> when (pulled.error) {
                ApiError.NotFound -> {
                    rev = null
                    dirty = local != empty
                }
                ApiError.Unauthorized -> {
                    signedOut()
                    return DocSync.SignedOut
                }
                else -> failed = true
            }
        }

        var attempts = 0
        while (dirty && !failed && attempts++ < MAX_PUSH_ATTEMPTS) {
            val json = toJson(local)
            if (Json.write(json).length > MAX_DOCUMENT_CHARS) {
                failed = true
                break
            }
            when (val pushed = api.putDocument(root, path, json, rev)) {
                is ApiResult.Ok -> {
                    rev = pushed.value
                    dirty = false
                }
                ApiResult.NotModified -> failed = true
                is ApiResult.Failed -> when (val error = pushed.error) {
                    is ApiError.PreconditionFailed -> {
                        val winner: RemoteDoc? = error.current
                        if (winner == null) {
                            failed = true
                        } else {
                            val remote = parse(winner.body) ?: return DocSync.Failed
                            local = withContext(cpu) { merge(local, remote) }
                            rev = winner.rev
                            dirty = local != remote
                        }
                    }
                    ApiError.Unauthorized -> {
                        signedOut()
                        return DocSync.SignedOut
                    }
                    else -> failed = true
                }
            }
        }
        withContext(io) { sync.save(name, SyncState(rev, dirty, toJson(local))) }
        if (failed && dirty) DocSync.Failed else DocSync.Synced(local)
    }

    // --- Reports and history ---

    override fun report(event: DeviceEvent) {
        synchronized(events) {
            if (events.size >= MAX_QUEUED) events.removeFirst()
            events.addLast(event)
        }
    }

    override fun recordWatched(entry: HistoryEntry) {
        synchronized(history) {
            if (history.size >= MAX_QUEUED) history.removeFirst()
            history.addLast(entry)
        }
    }

    override suspend fun flush(): Boolean {
        val current = account ?: return false
        val root = api.apiRoot(current.server) ?: return true
        if (!send(events, root, api::postReports)) return false
        return send(history, root, api::postHistory)
    }

    /** Sends one batch of [queue]. A batch the server could not take now goes back, ahead of newer items; one it refused is dropped. */
    private suspend fun <T> send(queue: ArrayDeque<T>, root: HttpUrl, post: suspend (HttpUrl, List<T>) -> ApiResult<Unit>): Boolean {
        val batch = synchronized(queue) { queue.take(MAX_BATCH).also { repeat(it.size) { queue.removeFirst() } } }
        if (batch.isEmpty()) return true
        val sent = post(root, batch)
        if ((sent as? ApiResult.Failed)?.error == ApiError.Unauthorized) {
            signedOut()
            return false
        }
        val error = (sent as? ApiResult.Failed)?.error
        val retry = error == ApiError.Network || error is ApiError.RateLimited || (error is ApiError.Rejected && error.status >= 500)
        if (retry) {
            synchronized(queue) {
                batch.asReversed().forEach { if (queue.size < MAX_QUEUED) queue.addFirst(it) }
            }
        }
        return true
    }

    private fun lineupName(sourceId: String) = "lineup:$sourceId"

    companion object {
        private const val SETTINGS = "settings"
        private const val CODE_LENGTH = 8
        private const val PAIRING_SECRET_BYTES = 32
        private const val HTTP_GONE = 410
        private const val MIN_ITERATIONS = 100_000
        private const val MAX_ITERATIONS = 10_000_000
        private const val MAX_PUSH_ATTEMPTS = 3
        private const val MAX_DOCUMENT_CHARS = 950_000
        private const val MAX_QUEUED = 100
        private const val MAX_BATCH = 50
    }
}
