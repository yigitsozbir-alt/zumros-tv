package tv.zumros.app.ui

import kotlinx.coroutines.CompletableDeferred
import tv.zumros.app.core.account.Account
import tv.zumros.app.core.account.AccountService
import tv.zumros.app.core.account.CatalogRefresh
import tv.zumros.app.core.account.DocSync
import tv.zumros.app.core.account.PairingCheck
import tv.zumros.app.core.account.PairingStart
import tv.zumros.app.core.account.PairingTicket
import tv.zumros.app.core.account.SignInError
import tv.zumros.app.core.account.SignInResult
import tv.zumros.app.core.account.SourceLocal
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.remote.Catalog
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.core.remote.HistoryEntry
import tv.zumros.app.core.remote.RemoteUser
import tv.zumros.app.core.remote.Role
import tv.zumros.app.core.remote.SigninCode
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.LineupDoc
import tv.zumros.app.core.sync.SettingsDoc
import tv.zumros.app.core.xtream.XtreamAccount

/**
 * The account and its server in memory. Synced documents merge with the real [LineupDoc] and
 * [SettingsDoc] rules, so ViewModel tests see what two devices would.
 */
internal class FakeAccountService(var now: () -> Long = { 1_000_000L }) : AccountService {
    override var defaultServer: String? = null

    /** The account on this device. */
    var account: Account? = null

    /** The catalog as the server holds it now; a catalog refresh brings it to the device. */
    var serverCatalog: Catalog? = null
    var revoked = false
    var online = true

    val serverLineups = HashMap<String, LineupDoc>()
    var serverSettings = SettingsDoc()
    private val localLineups = HashMap<String, LineupDoc>()
    private var localSettings = SettingsDoc()

    val queuedEvents = mutableListOf<DeviceEvent>()
    val sentEvents = mutableListOf<DeviceEvent>()
    val queuedHistory = mutableListOf<HistoryEntry>()
    val sentHistory = mutableListOf<HistoryEntry>()
    var catalogRefreshes = 0
    var lineupSyncs = 0
    var remoteSignOuts = 0

    /** When set, the next lineup sync waits for it, so a test can edit while one runs. */
    var lineupGate: CompletableDeferred<Unit>? = null

    /** Pairings opened by this device; the latest is the one the server still knows. */
    var pairingsStarted = 0
    var pairingChecks = 0
    var pairingApproved = false
    var pairingExpired = false
    var pairingDisabled = false

    /** When set, the next sign-in waits for it. */
    var signInGate: CompletableDeferred<Unit>? = null

    /** Signs this device in with [catalog] on the server and on the device. */
    fun signedIn(catalog: Catalog?) {
        serverCatalog = catalog
        account = Account(server = SERVER, token = "token", user = USER, deviceId = "device-1", catalog = catalog)
    }

    override suspend fun restore(): Account? = account

    override suspend fun signIn(server: String, username: String, password: String): SignInResult {
        signInGate?.let {
            signInGate = null
            it.await()
        }
        return when {
            server.isBlank() -> SignInResult.Failed(SignInError.NO_SERVER)
            !online -> SignInResult.Failed(SignInError.NETWORK)
            username.trim().lowercase() != USER.username || password != PASSWORD -> SignInResult.Failed(SignInError.INVALID_CREDENTIALS)
            else -> completeSignIn(server)
        }
    }

    override suspend fun signInWithCode(server: String, code: String): SignInResult = when {
        !online -> SignInResult.Failed(SignInError.NETWORK)
        code.uppercase().filter { it.isLetterOrDigit() } != CODE -> SignInResult.Failed(SignInError.INVALID_CREDENTIALS)
        else -> completeSignIn(server)
    }

    override suspend fun startPairing(server: String): PairingStart {
        if (server.isBlank()) return PairingStart.Failed(SignInError.NO_SERVER)
        if (!online) return PairingStart.Failed(SignInError.NETWORK)
        pairingsStarted++
        pairingApproved = false
        pairingExpired = false
        return PairingStart.Started(PairingTicket("pairing-$pairingsStarted", pairingCode(pairingsStarted), 5, ByteArray(32)))
    }

    override suspend fun checkPairing(server: String, ticket: PairingTicket): PairingCheck {
        pairingChecks++
        return when {
            !online -> PairingCheck.Failed(SignInError.NETWORK)
            ticket.id != "pairing-$pairingsStarted" || pairingExpired -> PairingCheck.Expired
            pairingDisabled -> PairingCheck.Failed(SignInError.ACCOUNT_DISABLED)
            !pairingApproved -> PairingCheck.Pending
            else -> PairingCheck.SignedIn((completeSignIn(server) as SignInResult.SignedIn).account)
        }
    }

    private fun completeSignIn(server: String): SignInResult {
        wipe()
        val signedIn = Account(server = server, token = "token", user = USER, deviceId = "device-2", catalog = serverCatalog)
        account = signedIn
        return SignInResult.SignedIn(signedIn)
    }

    override suspend fun signOut(remote: Boolean) {
        if (remote && account != null) remoteSignOuts++
        wipe()
    }

    private fun wipe() {
        account = null
        localLineups.clear()
        localSettings = SettingsDoc()
        queuedEvents.clear()
        queuedHistory.clear()
    }

    /** True if the server has signed this device out; it then keeps nothing. */
    private fun signedOut(): Boolean {
        if (account == null) return true
        if (!revoked) return false
        wipe()
        return true
    }

    override suspend fun refreshCatalog(): CatalogRefresh {
        if (signedOut()) return CatalogRefresh.SignedOut
        if (!online) return CatalogRefresh.Failed
        catalogRefreshes++
        val current = requireNotNull(account)
        val catalog = serverCatalog
        if (catalog == current.catalog) return CatalogRefresh.Unchanged
        val ids = catalog?.sources.orEmpty().map { it.id }.toSet()
        val updated = current.copy(catalog = catalog, local = current.local.filterKeys { it in ids })
        account = updated
        return CatalogRefresh.Changed(updated)
    }

    override suspend fun setSourceLocal(sourceId: String, local: SourceLocal) {
        account = account?.let { it.copy(local = it.local + (sourceId to local)) }
    }

    override suspend fun createSigninCode(): ApiResult<SigninCode> = when {
        signedOut() -> ApiResult.Failed(ApiError.Unauthorized)
        !online -> ApiResult.Failed(ApiError.Network)
        else -> ApiResult.Ok(SigninCode(CODE, now() + 600_000))
    }

    override fun serverNow(): Long = now()

    override suspend fun recordLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver) {
        if (account == null) return
        localLineups[sourceId] = (localLineups[sourceId] ?: LineupDoc()).record(prefs, resolver, now())
    }

    override suspend fun syncLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver): DocSync<LineupPrefs> {
        lineupGate?.let {
            lineupGate = null
            it.await()
        }
        if (signedOut()) return DocSync.SignedOut
        val recorded = (localLineups[sourceId] ?: LineupDoc()).record(prefs, resolver, now())
        localLineups[sourceId] = recorded
        if (!online) return DocSync.Failed
        lineupSyncs++
        val merged = recorded.merge(serverLineups[sourceId] ?: LineupDoc())
        serverLineups[sourceId] = merged
        localLineups[sourceId] = merged
        return DocSync.Synced(merged.toPrefs(prefs, resolver))
    }

    override suspend fun syncSettings(update: (SettingsDoc) -> SettingsDoc): DocSync<SettingsDoc> {
        if (signedOut()) return DocSync.SignedOut
        localSettings = update(localSettings)
        if (!online) return DocSync.Failed
        val merged = localSettings.merge(serverSettings)
        serverSettings = merged
        localSettings = merged
        return DocSync.Synced(merged)
    }

    override fun report(event: DeviceEvent) {
        queuedEvents += event
    }

    override fun recordWatched(entry: HistoryEntry) {
        queuedHistory += entry
    }

    override suspend fun flush(): Boolean {
        if (signedOut()) return false
        if (!online) return true
        sentEvents += queuedEvents
        queuedEvents.clear()
        sentHistory += queuedHistory
        queuedHistory.clear()
        return true
    }

    companion object {
        const val SERVER = "https://tv.example.com"
        const val PASSWORD = "correct horse"
        const val CODE = "7KQ4MZ2P"

        fun pairingCode(n: Int) = "PAIR-%04d".format(n)
        val USER = RemoteUser(id = "u1", username = "zumra", displayName = "Zümra", role = Role.USER)

        fun catalogOf(vararg sources: CatalogSource, revision: String = "c1") = Catalog(revision, etag = null, sources = sources.toList())

        fun m3u(id: String, url: String, name: String = "List $id", version: Int = 1, position: Int = 0) =
            CatalogSource(id, name, position, version, CatalogSource.Config.M3u(url))

        fun xtream(id: String, account: XtreamAccount, name: String = "Provider $id", version: Int = 1, position: Int = 0) =
            CatalogSource(id, name, position, version, CatalogSource.Config.Xtream(account))
    }
}
