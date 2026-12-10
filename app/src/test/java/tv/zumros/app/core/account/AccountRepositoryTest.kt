package tv.zumros.app.core.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string
import tv.zumros.app.core.remote.ApiClient
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.DeviceInfo
import tv.zumros.app.core.remote.Pbkdf2
import tv.zumros.app.core.storage.SealedFile
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.core.remote.HistoryEntry
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.SyncStateStore
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator

class AccountRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private var now = 1_000_000L

    // The fake server's state.
    private val salt = ByteArray(16) { (it * 7).toByte() }
    private val password = "correct horse battery"
    private var catalogRevision = 1
    private var catalogBody = catalog(m3u("s1", "Home", "https://example.com/list.m3u?token=CANARY"))
    private val documents = HashMap<String, Pair<Long, String>>()
    private var nextPutConflict: Pair<Long, String>? = null
    private var revoked = false
    private var reportsDown = false
    private var loginStatus: MockResponse? = null
    private var pairingSecret: String? = null
    private var pairingState = "pending"

    @Before
    fun setUp() {
        root = temp.newFolder()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return handle(request)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun handle(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty().removePrefix("/api/v1/")
        val authorized = request.getHeader("Authorization") == "Bearer $TOKEN" && !revoked
        if (!path.startsWith("auth/") && !path.startsWith("pairing") && !authorized) return error(401, "unauthorized")
        return when {
            path == "auth/prelogin" -> json(
                """{"kdf":{"algorithm":"PBKDF2-HMAC-SHA256","iterations":$ITERATIONS,"salt":"${b64(salt)}"}}""",
            )
            path == "auth/login" -> loginStatus ?: run {
                val body = Json.parse(request.body.readUtf8()).asObject()!!
                val expected = b64(Pbkdf2.sha256(password.toByteArray(), salt, ITERATIONS))
                if (body.string("authKey") != expected || body.string("username") != "user-test") {
                    error(401, "invalid_credentials")
                } else {
                    json(signedIn())
                }
            }
            path == "auth/code-login" -> {
                val body = Json.parse(request.body.readUtf8()).asObject()!!
                if (body.string("code") == "7KQ4MZ2P") json(signedIn()) else error(401, "invalid_credentials")
            }
            path == "pairing" -> {
                val body = Json.parse(request.body.readUtf8()).asObject()!!
                pairingSecret = body.string("secret")
                assertEquals("android-tv", body.obj("device")?.string("platform"))
                json("""{"pairing":{"id":"$PAIRING_ID","code":"7KQ4-MZ2P","expiresAt":${now + 900_000},"interval":5}}""")
                    .setResponseCode(201)
            }
            path == "pairing/$PAIRING_ID/claim" -> {
                val body = Json.parse(request.body.readUtf8()).asObject()!!
                when {
                    body.string("secret") != pairingSecret || pairingState == "expired" -> error(410, "pairing_expired")
                    pairingState == "disabled" -> error(403, "account_disabled")
                    pairingState == "approved" -> json("""{"status":"approved",${signedIn().removePrefix("{")}""")
                    else -> json("""{"status":"pending"}""")
                }
            }
            path == "auth/logout" -> MockResponse().setResponseCode(204)
            path == "catalog" -> if (request.getHeader("If-None-Match") == "W/\"c$catalogRevision\"") {
                MockResponse().setResponseCode(304)
            } else {
                json(catalogBody).setHeader("ETag", "W/\"c$catalogRevision\"")
            }
            path.startsWith("me/lineups/") || path == "me/settings" -> document(path, request)
            path == "me/reports" || path == "me/history" ->
                if (reportsDown) error(503, "unavailable") else MockResponse().setResponseCode(204)
            else -> error(404, "not_found")
        }
    }

    private fun document(path: String, request: RecordedRequest): MockResponse {
        val stored = documents[path]
        if (request.method == "GET") {
            stored ?: return error(404, "not_found")
            if (request.getHeader("If-None-Match") == "\"${stored.first}\"") return MockResponse().setResponseCode(304)
            return json("""{"rev":${stored.first},"updatedAt":1,"doc":${stored.second}}""")
        }
        nextPutConflict?.let { conflict ->
            nextPutConflict = null
            documents[path] = conflict
            return MockResponse().setResponseCode(412).setBody(
                """{"error":{"code":"precondition_failed","message":"x"},"current":{"rev":${conflict.first},"updatedAt":1,"doc":${conflict.second}}}""",
            )
        }
        val ifMatch = request.getHeader("If-Match")
        val ok = if (stored == null) request.getHeader("If-None-Match") == "*" else ifMatch == "\"${stored.first}\""
        if (!ok) return error(412, "precondition_failed")
        val doc = Json.parse(request.body.readUtf8()).asObject()!!["doc"]
        val rev = (stored?.first ?: 0) + 1
        documents[path] = rev to Json.write(doc)
        return json("""{"rev":$rev,"updatedAt":1}""")
    }

    private fun signedIn() =
        """{"token":"$TOKEN","session":{"user":{"id":"u1","username":"user-test","displayName":"User","role":"user"},""" +
            """"device":{"id":"d1"},"serverTime":${now + 5_000}}}"""

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun error(status: Int, code: String) =
        MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code","message":"x"}}""")

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun repository(cleartext: Boolean = true) = AccountRepository(
        api = ApiClient(OkHttpClient(), token = { current?.currentToken() }, allowCleartext = cleartext),
        store = AccountStore(SealedFile(File(root, "account.bin"), { key }, MAGIC, 64 * 1024), Dispatchers.Unconfined),
        sync = SyncStateStore(File(root, "sync")),
        device = { DeviceInfo("Test TV", DeviceInfo.Platform.TV, "0.2.0") },
        clock = { now },
        io = Dispatchers.Unconfined,
        cpu = Dispatchers.Unconfined,
        defaultServer = null,
    ).also { current = it }

    private var current: AccountRepository? = null
    private val address get() = server.url("/").toString()

    private fun signedInRepository(): AccountRepository = repository().also {
        runBlocking { assertTrue(it.signIn(address, "User-Test ", password) is SignInResult.SignedIn) }
    }

    @Test
    fun `signs in with the derived key, keeps the session encrypted and fetches the catalog`() = runBlocking {
        val repository = repository()

        val result = repository.signIn(address, "User-Test ", password)

        val account = (result as SignInResult.SignedIn).account
        assertEquals("u1", account.user.id)
        assertEquals(5_000L, account.clockOffsetMs)
        assertEquals(listOf("s1"), account.catalog?.sources?.map { it.id })
        val login = requests.first { it.path == "/api/v1/auth/login" }.body.readUtf8()
        assertFalse("the password itself is never sent", login.contains(password))
        val stored = File(root, "account.bin").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(stored.contains(TOKEN))
        assertFalse(stored.contains("CANARY"))
        assertEquals(account, repository().restore())
    }

    @Test
    fun `sign-in failures say why`() = runBlocking {
        assertEquals(SignInResult.Failed(SignInError.INVALID_CREDENTIALS), repository().signIn(address, "user-test", "wrong password"))
        loginStatus = MockResponse().setResponseCode(429).setHeader("Retry-After", "30")
            .setBody("""{"error":{"code":"rate_limited","message":"x"}}""")
        assertEquals(SignInResult.Failed(SignInError.RATE_LIMITED, 30), repository().signIn(address, "user-test", password))
        loginStatus = MockResponse().setResponseCode(403).setBody("""{"error":{"code":"account_disabled","message":"x"}}""")
        assertEquals(SignInResult.Failed(SignInError.ACCOUNT_DISABLED), repository().signIn(address, "user-test", password))
        assertEquals(SignInResult.Failed(SignInError.NO_SERVER), repository().signIn("", "user-test", password))
        server.shutdown()
        assertEquals(SignInResult.Failed(SignInError.NETWORK), repository().signIn(address, "user-test", password))
    }

    @Test
    fun `a bearer token is never sent over cleartext http unless allowed`() = runBlocking {
        assertEquals(SignInResult.Failed(SignInError.NO_SERVER), repository(cleartext = false).signIn(address, "user-test", password))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a sign-in code is accepted in any case and with its dash`() = runBlocking {
        assertTrue(repository().signInWithCode(address, " 7kq4-mz2p ") is SignInResult.SignedIn)
        assertEquals(SignInResult.Failed(SignInError.INVALID_CREDENTIALS), repository().signInWithCode(address, "AAAA-BBBB"))
    }

    @Test
    fun `a pairing waits for the administrator, then signs in with the device's own secret`() = runBlocking {
        val repository = repository()

        val ticket = (repository.startPairing(address) as PairingStart.Started).ticket
        assertEquals("7KQ4-MZ2P", ticket.code)
        assertEquals(5, ticket.intervalSeconds)
        assertEquals(32, Base64.getDecoder().decode(pairingSecret).size)
        assertFalse("the secret never shows in logs", ticket.toString().contains(pairingSecret!!))
        assertFalse(ticket.toString().contains("7KQ4"))
        assertTrue(requests.none { it.getHeader("Authorization") != null })

        assertEquals(PairingCheck.Pending, repository.checkPairing(address, ticket))
        assertNull(repository.restore())

        pairingState = "approved"
        val account = (repository.checkPairing(address, ticket) as PairingCheck.SignedIn).account
        assertEquals("u1", account.user.id)
        assertEquals(listOf("s1"), account.catalog?.sources?.map { it.id })
        assertEquals(account, repository().restore())
        val stored = File(root, "account.bin").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(stored.contains(TOKEN))
        assertFalse(stored.contains(pairingSecret!!))
    }

    @Test
    fun `an expired, disabled or unreachable pairing says so`() = runBlocking {
        val repository = repository()
        val ticket = (repository.startPairing(address) as PairingStart.Started).ticket
        val forged = PairingTicket(ticket.id, ticket.code, ticket.intervalSeconds, ByteArray(32))

        assertEquals("another device's secret claims nothing", PairingCheck.Expired, repository.checkPairing(address, forged))
        pairingState = "disabled"
        assertEquals(PairingCheck.Failed(SignInError.ACCOUNT_DISABLED), repository.checkPairing(address, ticket))
        pairingState = "expired"
        assertEquals(PairingCheck.Expired, repository.checkPairing(address, ticket))
        assertEquals(PairingStart.Failed(SignInError.NO_SERVER), repository(cleartext = false).startPairing(address))
        server.shutdown()
        assertEquals(PairingCheck.Failed(SignInError.NETWORK), repository.checkPairing(address, ticket))
        assertNull(repository.restore())
    }

    @Test
    fun `the catalog is fetched again only when it changed, and dropped sources lose their local notes`() = runBlocking {
        val repository = signedInRepository()
        repository.setSourceLocal("s1", SourceLocal(cachedVersion = 1))

        assertEquals(CatalogRefresh.Unchanged, repository.refreshCatalog())

        catalogRevision = 2
        catalogBody = catalog(xtream("s2", "Provider"))
        val changed = repository.refreshCatalog() as CatalogRefresh.Changed
        val source = changed.account.catalog!!.sources.single()
        assertEquals("s2", source.id)
        assertEquals("demo", (source.config as CatalogSource.Config.Xtream).account.username)
        assertEquals(emptyMap<String, SourceLocal>(), changed.account.local)
    }

    @Test
    fun `a revoked device is signed out and keeps nothing`() = runBlocking {
        val repository = signedInRepository()
        repository.syncLineup("s1", LineupPrefs(favorites = setOf("a")), KeyResolver(listOf("a")))

        revoked = true

        assertEquals(CatalogRefresh.SignedOut, repository.refreshCatalog())
        assertNull(repository.restore())
        assertNull(repository().restore())
        assertFalse(File(root, "account.bin").exists())
        assertTrue(File(root, "sync").listFiles().isNullOrEmpty())
    }

    @Test
    fun `a lineup is created, then left alone while nothing changed`() = runBlocking {
        val repository = signedInRepository()
        val resolver = KeyResolver(listOf("a", "b"))

        val first = repository.syncLineup("s1", LineupPrefs(favorites = setOf("a")), resolver)
        val second = repository.syncLineup("s1", LineupPrefs(favorites = setOf("a")), resolver)

        assertEquals(DocSync.Synced(LineupPrefs(favorites = setOf("a"))), first)
        assertEquals(DocSync.Synced(LineupPrefs(favorites = setOf("a"))), second)
        val puts = requests.filter { it.method == "PUT" }
        assertEquals(1, puts.size)
        assertEquals("*", puts.single().getHeader("If-None-Match"))
        assertEquals("\"1\"", requests.last { it.method == "GET" && it.path!!.contains("lineups") }.getHeader("If-None-Match"))
    }

    @Test
    fun `another device's edits arrive merged with this device's`() = runBlocking {
        val tv = signedInRepository()
        val resolver = KeyResolver(listOf("a", "b", "c"))
        tv.syncLineup("s1", LineupPrefs(favorites = setOf("a")), resolver)

        // The phone (another sync state) hides c later.
        val phoneRoot = temp.newFolder()
        val phone = AccountRepository(
            api = ApiClient(OkHttpClient(), token = { TOKEN }, allowCleartext = true),
            store = AccountStore(SealedFile(File(phoneRoot, "account.bin"), { key }, MAGIC, 64 * 1024), Dispatchers.Unconfined),
            sync = SyncStateStore(File(phoneRoot, "sync")),
            device = { DeviceInfo("Phone", DeviceInfo.Platform.PHONE, "0.2.0") },
            clock = { now },
            io = Dispatchers.Unconfined,
            cpu = Dispatchers.Unconfined,
            defaultServer = null,
        )
        assertTrue(phone.signIn(address, "user-test", password) is SignInResult.SignedIn)
        now += 10_000
        val phoneView = phone.syncLineup("s1", LineupPrefs(), resolver) as DocSync.Synced
        assertEquals(setOf("a"), phoneView.value.favorites)
        phone.syncLineup("s1", phoneView.value.copy(hidden = setOf("c")), resolver)

        now += 10_000
        val tvView = tv.syncLineup("s1", LineupPrefs(favorites = setOf("a", "b")), resolver) as DocSync.Synced

        assertEquals(LineupPrefs(favorites = setOf("a", "b"), hidden = setOf("c")), tvView.value)
    }

    @Test
    fun `a lost write race is merged and written again`() = runBlocking {
        val repository = signedInRepository()
        val resolver = KeyResolver(listOf("a", "b"))
        repository.syncLineup("s1", LineupPrefs(favorites = setOf("a")), resolver)
        val winner = Json.write(
            mapOf("schema" to 1, "hidden" to mapOf(tv.zumros.app.core.sync.SyncKeys.hash("b") to mapOf("on" to true, "at" to now + 1))),
        )
        nextPutConflict = 7L to winner

        val result = repository.syncLineup("s1", LineupPrefs(favorites = setOf("a", "b")), resolver) as DocSync.Synced

        assertEquals(LineupPrefs(favorites = setOf("a", "b"), hidden = setOf("b")), result.value)
        assertEquals("\"7\"", requests.last { it.method == "PUT" }.getHeader("If-Match"))
        val stored = Json.parse(documents.getValue("me/lineups/s1").second).asObject()!!
        assertTrue(stored.obj("hidden")!!.isNotEmpty())
    }

    @Test
    fun `a document from a newer app version is never overwritten`() = runBlocking {
        val repository = signedInRepository()
        documents["me/lineups/s1"] = 3L to """{"schema":2}"""

        assertEquals(DocSync.Failed, repository.syncLineup("s1", LineupPrefs(favorites = setOf("a")), KeyResolver(listOf("a"))))
        assertTrue(requests.none { it.method == "PUT" })
    }

    @Test
    fun `reports and history are sent once, and kept while the server can't take them`() = runBlocking {
        val repository = signedInRepository()
        repository.report(DeviceEvent(at = 5, kind = DeviceEvent.Kind.PLAYBACK_ERROR, sourceId = "s1", channelKeyHash = "h1", code = "network"))
        repository.recordWatched(HistoryEntry("s1", "h1", "News", startedAt = 1, watchedSeconds = 60))

        reportsDown = true
        assertTrue(repository.flush())
        reportsDown = false
        assertTrue(repository.flush())
        assertTrue(repository.flush())

        val reports = requests.filter { it.path == "/api/v1/me/reports" }.map { it.body.readUtf8() }
        val history = requests.filter { it.path == "/api/v1/me/history" }.map { it.body.readUtf8() }
        assertEquals(2, reports.size)
        assertEquals(reports[0], reports[1])
        assertTrue(reports[1].contains("\"kind\":\"playback_error\""))
        assertEquals(2, history.size)
        assertEquals(history[0], history[1])
        assertTrue(history[1].contains("\"watchedSeconds\":60"))
    }

    @Test
    fun `a flush answered unauthorized signs the device out`() = runBlocking {
        val repository = signedInRepository()
        repository.report(DeviceEvent(at = 5, kind = DeviceEvent.Kind.PLAYLIST_LOADED, sourceId = "s1"))
        revoked = true

        assertFalse(repository.flush())
        assertNull(repository.restore())
    }

    private fun catalog(vararg sources: String) = """{"revision":"c1","serverTime":1,"sources":[${sources.joinToString(",")}]}"""

    private fun m3u(id: String, name: String, url: String) =
        """{"id":"$id","name":"$name","kind":"m3u","position":0,"version":1,"updatedAt":1,"m3u":{"url":"$url"}}"""

    private fun xtream(id: String, name: String) =
        """{"id":"$id","name":"$name","kind":"xtream","position":0,"version":1,"updatedAt":1,""" +
            """"xtream":{"server":"http://example.com:8080","username":"demo","password":"S3cret"}}"""

    private companion object {
        const val TOKEN = "zt1_testtokentesttokentesttokentesttokentestt"
        const val PAIRING_ID = "3f2c1a9e-8b7d-4c6e-9a5f-1e2d3c4b5a69"
        const val ITERATIONS = 100_000
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
    }
}
