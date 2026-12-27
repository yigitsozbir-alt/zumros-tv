package tv.zumros.app.core.account

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string
import tv.zumros.app.core.remote.ApiClient
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.DeviceInfo
import tv.zumros.app.core.remote.Pbkdf2
import tv.zumros.app.core.remote.Role
import tv.zumros.app.core.storage.SealedFile
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.SettingsDoc
import tv.zumros.app.core.sync.SyncStateStore
import tv.zumros.app.core.watch.InboxLive
import tv.zumros.app.core.watch.LineState
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomEnding
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.RoomLive
import tv.zumros.app.core.watch.RoomLiveState
import tv.zumros.app.core.watch.WatchRepository
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.KeyGenerator

/**
 * The ecosystem's integration scenario, end to end over HTTP: the app's own sign-in, catalog and
 * sync code ([AccountRepository], [ApiClient], encrypted [AccountStore]) on a phone and a TV,
 * against the real Worker and a local D1 that `tools/integration/local-server.sh` starts.
 * The administrator's steps call the admin API as the panel does, with his session.
 *
 * Accounts, passwords and the sources are synthetic and made up per run; the sources' addresses
 * are on example.com and are never fetched. Runs only where ZUMROS_IT_BASE_URL names that local
 * server (CI's integration job); `app/build.gradle.kts` leaves it out of other unit test runs.
 */
class LiveServerScenarioTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val base = checkNotNull(System.getenv("ZUMROS_IT_BASE_URL")) { "ZUMROS_IT_BASE_URL is not set" }
    private val bootstrapToken = checkNotNull(System.getenv("ZUMROS_IT_BOOTSTRAP_TOKEN")) { "ZUMROS_IT_BOOTSTRAP_TOKEN is not set" }
    private val http = OkHttpClient()
    private val run = UUID.randomUUID().toString().take(8)
    private val sourceUrl = "https://example.com/it-$run/list.m3u8"

    @Test
    fun anAdminSharesASourceWithAUserWhosePhoneAndTvFollowItUntilTheTvIsRevoked() = runBlocking {
        val adminPassword = randomPassword()
        val userPassword = randomPassword()

        // (1) Yiğit, the first account, is set up with the bootstrap token and signs in on his phone.
        val setup = call(
            "POST",
            "/setup",
            body = mapOf(
                "bootstrapToken" to bootstrapToken,
                "username" to "yigit",
                "displayName" to "Yiğit",
                "password" to passwordSetup(adminPassword),
            ),
        )
        assertEquals(setup.text, 201, setup.status)
        val adminPhone = device("admin-phone", DeviceInfo.Platform.PHONE)
        val admin = signedIn(adminPhone.signIn(base, "yigit", adminPassword))
        assertEquals(Role.ADMIN, admin.user.role)
        val adminToken = checkNotNull(adminPhone.currentToken())

        // He creates Zümra's account; she sets her password with the invite.
        val created = call(
            "POST",
            "/admin/users",
            token = adminToken,
            body = mapOf("username" to "zumra", "displayName" to "Zümra", "role" to "user"),
        )
        assertEquals(created.text, 201, created.status)
        val inviteCode = checkNotNull(created.json.obj("invite")?.string("code"))
        val accepted = call("POST", "/auth/accept-invite", body = mapOf("code" to inviteCode, "password" to passwordSetup(userPassword)))
        assertEquals(accepted.text, 200, accepted.status)

        // (2) Yiğit adds his own source. (3) Zümra, signed in on a phone, does not get it.
        val adminUrl = "https://example.com/it-$run/admin.m3u8"
        val adminSource = addSource(adminToken, "Admin list $run", adminUrl)
        assertEquals(201, adminSource.status)
        val adminSourceId = checkNotNull(adminSource.json.obj("source")?.string("id"))
        val phone = device("phone", DeviceInfo.Platform.PHONE)
        val zumra = signedIn(phone.signIn(base, "zumra", userPassword))
        assertEquals(Role.USER, zumra.user.role)
        assertEquals(emptyList<String>(), m3uUrls(zumra))

        // (4) Zümra adds a source of their own; (5) the phone's next sync brings it, with its address.
        val userToken = checkNotNull(phone.currentToken())
        val added = addSource(userToken, "Own list $run", sourceUrl)
        assertEquals(added.text, 201, added.status)
        val sourceId = checkNotNull(added.json.obj("source")?.string("id"))
        assertEquals(listOf(sourceUrl), m3uUrls((phone.refreshCatalog() as CatalogRefresh.Changed).account))

        // (6) Neither account can read, change or copy the other's source, nor may a user open the
        // admin routes. The administrator's own catalog holds only the administrator's source.
        for ((token, id) in listOf(userToken to adminSourceId, adminToken to sourceId)) {
            assertEquals(404, call("GET", "/me/sources/$id", token = token).status)
            assertEquals(404, call("PATCH", "/me/sources/$id", token = token, body = mapOf("name" to "Mine")).status)
            assertEquals(404, call("DELETE", "/me/sources/$id", token = token).status)
        }
        assertEquals(409, addSource(adminToken, "Copy", sourceUrl).status)
        assertEquals(403, call("GET", "/admin/users", token = userToken).status)
        assertEquals(listOf(adminUrl), m3uUrls((adminPhone.refreshCatalog() as CatalogRefresh.Changed).account))

        // (7) The phone synchronizes the catalog: nothing new since the last sync.
        assertEquals(CatalogRefresh.Unchanged, phone.refreshCatalog())

        // (8) The TV signs in with a code from her phone and synchronizes the same catalog.
        val code = phone.createSigninCode() as ApiResult.Ok
        val tv = device("tv", DeviceInfo.Platform.TV)
        val tvAccount = signedIn(tv.signInWithCode(base, code.value.code))
        assertEquals(zumra.user.id, tvAccount.user.id)
        assertEquals(listOf(sourceUrl), m3uUrls(tvAccount))
        assertEquals(CatalogRefresh.Unchanged, tv.refreshCatalog())

        // Her preferences follow her: a favorite and the active source set on the phone reach the TV.
        val resolver = KeyResolver(listOf("id:news", "id:sport"))
        phone.syncLineup(sourceId, LineupPrefs(favorites = setOf("id:news")), resolver)
        phone.syncSettings { it.withActiveSource(sourceId, phone.serverNow()) }
        val tvLineup = tv.syncLineup(sourceId, LineupPrefs(), resolver) as DocSync.Synced
        assertEquals(setOf("id:news"), tvLineup.value.favorites)
        val tvSettings = tv.syncSettings { it } as DocSync.Synced
        assertEquals(sourceId, tvSettings.value.activeSource?.value)

        // (9) Zümra disables the source; (10) both devices' next sync drops it.
        val disabled = call("PATCH", "/me/sources/$sourceId", token = userToken, body = mapOf("enabled" to false))
        assertEquals(disabled.text, 200, disabled.status)
        for (each in listOf(phone, tv)) {
            val refreshed = each.refreshCatalog() as CatalogRefresh.Changed
            assertEquals(emptyList<String>(), m3uUrls(refreshed.account))
        }

        // (11) He revokes the TV: its next request signs it out and deletes its secrets. The phone stays.
        val devices = call("GET", "/admin/devices", token = adminToken)
        val tvRow = devices.json.list("devices").orEmpty().mapNotNull { it.asObject() }
            .single { it.string("id") == tvAccount.deviceId }
        assertEquals("android-tv", tvRow.string("platform"))
        assertEquals(204, call("POST", "/admin/devices/${tvAccount.deviceId}/revoke", token = adminToken).status)

        assertEquals(CatalogRefresh.SignedOut, tv.refreshCatalog())
        assertNull(tv.currentToken())
        assertNull(tv.restore())
        assertFalse(tv.isSignedInOnDisk())
        assertEquals(401, call("GET", "/catalog", token = tvAccount.token).status)
        assertEquals(CatalogRefresh.Unchanged, phone.refreshCatalog())
        assertNotNull(phone.currentToken())

        // The phone's stored account is sealed: its token and the source's address are not readable on disk.
        val sealed = phone.storeBytes().toString(Charsets.ISO_8859_1)
        assertFalse("token on disk", sealed.contains(userToken))
        assertFalse("source address on disk", sealed.contains(sourceUrl))

        // Re-enabled, the source returns to the phone only.
        call("PATCH", "/me/sources/$sourceId", token = userToken, body = mapOf("enabled" to true))
        val back = phone.refreshCatalog() as CatalogRefresh.Changed
        assertEquals(listOf(sourceUrl), m3uUrls(back.account))
        assertEquals(CatalogRefresh.SignedOut, tv.refreshCatalog())

        // (12) A new TV pairs with nothing typed on it: it shows a code, Yiğit approves it for
        // Zümra in the panel, and only that TV, holding its own secret, receives the session.
        val pairedTv = device("paired-tv", DeviceInfo.Platform.TV)
        val ticket = (pairedTv.startPairing(base) as PairingStart.Started).ticket
        assertEquals(PairingCheck.Pending, pairedTv.checkPairing(base, ticket))
        val approval = mapOf("code" to ticket.code, "userId" to zumra.user.id)
        assertEquals("a user cannot approve a TV", 403, call("POST", "/admin/pairings", token = userToken, body = approval).status)
        val stranger = PairingTicket(ticket.id, ticket.code, ticket.intervalSeconds, ByteArray(32) { 7 })
        assertEquals(PairingCheck.Pending, pairedTv.checkPairing(base, ticket))
        val approved = call("POST", "/admin/pairings", token = adminToken, body = approval)
        assertEquals(approved.text, 200, approved.status)
        assertEquals("the code alone claims nothing", PairingCheck.Expired, device("other", DeviceInfo.Platform.TV).checkPairing(base, stranger))
        val paired = (pairedTv.checkPairing(base, ticket) as PairingCheck.SignedIn).account
        assertEquals(zumra.user.id, paired.user.id)
        assertEquals(listOf(sourceUrl), m3uUrls(paired))
        assertEquals("an approval signs in one device", PairingCheck.Expired, pairedTv.checkPairing(base, ticket))

        // (13) A room between Zümra's paired TV and Yiğit: friends first, then an invitation, then
        // the live connection. The channel passes by its name; no address leaves either device.
        val watchTv = WatchRepository(pairedTv.api, pairedTv.repository, http)
        val watchAdmin = WatchRepository(adminPhone.api, adminPhone.repository, http)
        val friendCode = (watchTv.createFriendCode() as ApiResult.Ok).value.code
        assertEquals(201, call("POST", "/friends/requests", token = adminToken, body = mapOf("code" to friendCode)).status)
        assertEquals(listOf(admin.user.id), (watchTv.friends() as ApiResult.Ok).value.incoming.map { it.userId })
        assertTrue(watchTv.answerFriend(admin.user.id, accept = true) is ApiResult.Ok)
        assertEquals(listOf(zumra.user.id), (watchAdmin.friends() as ApiResult.Ok).value.friends.map { it.userId })

        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1) + SupervisorJob())
        // The TV asks for nothing by itself: the server tells it that there is something to ask for.
        val news = Channel<Unit>(Channel.UNLIMITED)
        val inbox = InboxLive(watchTv, scope) { news.trySend(Unit) }
        scope.launch { inbox.start() }
        withTimeout(15_000) { news.receive() }
        val room = (watchAdmin.createRoom("Cuma gecesi", everyoneChooses = true) as ApiResult.Ok).value
        assertEquals("nobody joins uninvited", ApiError.NotFound, (watchTv.join(room.id) as ApiResult.Failed).error)
        assertTrue("a room of his is no news for her", news.tryReceive().isFailure)
        assertTrue(watchAdmin.invite(room.id, zumra.user.id) is ApiResult.Ok)
        withTimeout(5_000) { news.receive() }
        assertEquals(listOf(RoomInvite(room.id, Person(admin.user.id, "Yiğit"))), (watchTv.rooms() as ApiResult.Ok).value.invites)
        assertTrue(watchTv.join(room.id) is ApiResult.Ok)

        val onTv = RoomLive(room.id, watchTv, scope, System::currentTimeMillis) { UUID.randomUUID().toString() }
        val onPhone = RoomLive(room.id, watchAdmin, scope, System::currentTimeMillis) { UUID.randomUUID().toString() }
        try {
            onTv.start()
            onTv.awaits { it.status == LiveStatus.OPEN }
            onPhone.start()
            onPhone.awaits { live -> live.status == LiveStatus.OPEN && live.room?.members?.all { it.online } == true }

            assertTrue(onTv.choose(RoomChannel("Örnek Spor", "ornek.spor"), ifRev = 0))
            val moved = onPhone.awaits { it.room?.channel != null }.room
            assertEquals(RoomChannel("Örnek Spor", "ornek.spor"), moved?.channel)
            assertEquals(zumra.user.id, moved?.channelBy)

            onTv.say("Hazırım")
            assertEquals("Hazırım", onPhone.awaits { it.lines.isNotEmpty() }.lines.single().text)
            onTv.awaits { live -> live.lines.singleOrNull()?.state == LineState.SENT }
            onPhone.react("👏")
            assertEquals("👏", onTv.awaits { it.reactions.isNotEmpty() }.reactions.single().emoji)
            // An address is refused: it could hand somebody's subscription to the room.
            onTv.say("https://example.com/live/user/secret/1.m3u8")
            onTv.awaits { live -> live.lines.any { it.state == LineState.REFUSED } }
            assertEquals(1, onPhone.state.value.lines.size)

            // (14) A revoked TV is out of the room at once, and signs itself out.
            assertEquals(204, call("POST", "/admin/devices/${paired.deviceId}/revoke", token = adminToken).status)
            assertEquals(RoomEnding.SESSION, onTv.awaits { it.status == LiveStatus.ENDED }.ending)
            withTimeout(5_000) { news.receive() }
            assertEquals(ApiError.Unauthorized, (watchTv.rooms() as ApiResult.Failed).error)
            assertNull(pairedTv.currentToken())
            assertFalse(pairedTv.isSignedInOnDisk())
            assertTrue(watchAdmin.close(room.id) is ApiResult.Ok)
            assertEquals(RoomEnding.CLOSED, onPhone.awaits { it.status == LiveStatus.ENDED }.ending)
        } finally {
            onTv.stop()
            onPhone.stop()
            scope.cancel()
        }
    }

    private suspend fun RoomLive.awaits(condition: (RoomLiveState) -> Boolean): RoomLiveState =
        withTimeout(15_000) { state.first(condition) }

    // ---- Devices ----

    private inner class Device(val root: File, val repository: AccountRepository, val api: ApiClient) {
        suspend fun signIn(server: String, username: String, password: String) = repository.signIn(server, username, password)
        suspend fun signInWithCode(server: String, code: String) = repository.signInWithCode(server, code)
        suspend fun startPairing(server: String) = repository.startPairing(server)
        suspend fun checkPairing(server: String, ticket: PairingTicket) = repository.checkPairing(server, ticket)
        suspend fun refreshCatalog() = repository.refreshCatalog()
        suspend fun createSigninCode() = repository.createSigninCode()
        suspend fun syncLineup(sourceId: String, prefs: LineupPrefs, resolver: KeyResolver) = repository.syncLineup(sourceId, prefs, resolver)
        suspend fun syncSettings(update: (SettingsDoc) -> SettingsDoc) = repository.syncSettings(update)
        suspend fun restore() = repository.restore()
        fun serverNow() = repository.serverNow()
        fun currentToken() = repository.currentToken()
        fun storeBytes(): ByteArray = File(root, "account.bin").readBytes()
        fun isSignedInOnDisk(): Boolean = File(root, "account.bin").exists()
    }

    private fun device(name: String, platform: DeviceInfo.Platform): Device {
        val root = temp.newFolder(name)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        lateinit var repository: AccountRepository
        val api = ApiClient(http, token = { repository.currentToken() }, allowCleartext = true)
        repository = AccountRepository(
            api = api,
            store = AccountStore(SealedFile(File(root, "account.bin"), { key }, MAGIC, 1024 * 1024), Dispatchers.IO),
            sync = SyncStateStore(File(root, "sync")),
            device = { DeviceInfo("IT $name", platform, "0.2.0-it") },
            clock = System::currentTimeMillis,
            io = Dispatchers.IO,
            cpu = Dispatchers.Default,
            defaultServer = base,
        )
        return Device(root, repository, api)
    }

    private fun signedIn(result: SignInResult): Account {
        assertTrue("sign-in failed: $result", result is SignInResult.SignedIn)
        return (result as SignInResult.SignedIn).account
    }

    private fun m3uUrls(account: Account): List<String> =
        account.catalog?.sources.orEmpty().map { (it.config as CatalogSource.Config.M3u).url }

    // ---- The administrator's HTTP calls ----

    private class Reply(val status: Int, val text: String) {
        val json: Map<String, Any?> get() = Json.parse(text).asObject().orEmpty()
    }

    /** Adds an M3U source to the account [token] belongs to, as the web page does. */
    private fun addSource(token: String, name: String, url: String): Reply =
        call("POST", "/me/sources", token = token, body = mapOf("name" to name, "kind" to "m3u", "m3u" to mapOf("url" to url)))

    private fun call(method: String, path: String, token: String? = null, body: Any? = null): Reply {
        val requestBody = body?.let { Json.write(it).toRequestBody(JSON) }
            ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody(null)
        val request = Request.Builder()
            .url("$base/api/v1$path")
            .method(method, requestBody)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .build()
        http.newCall(request).execute().use { response ->
            return Reply(response.code, response.body.string())
        }
    }

    /** What a client sends to set a password: a fresh salt and the PBKDF2 key, never the password. */
    private fun passwordSetup(password: String): Map<String, Any?> {
        val salt = ByteArray(Pbkdf2.SALT_BYTES).also(SecureRandom()::nextBytes)
        val key = Pbkdf2.sha256(password.toByteArray(Charsets.UTF_8), salt, Pbkdf2.ITERATIONS)
        return mapOf(
            "salt" to Base64.getEncoder().encodeToString(salt),
            "iterations" to Pbkdf2.ITERATIONS,
            "authKey" to Base64.getEncoder().encodeToString(key),
        )
    }

    private fun randomPassword(): String = "it-" + UUID.randomUUID().toString()

    private companion object {
        val JSON = "application/json".toMediaType()
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
    }
}
