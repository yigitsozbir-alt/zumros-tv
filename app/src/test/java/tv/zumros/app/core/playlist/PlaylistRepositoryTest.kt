package tv.zumros.app.core.playlist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamOutput

class PlaylistRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private lateinit var repository: PlaylistRepository

    private val twoChannels = """
        #EXTM3U
        #EXTINF:-1 tvg-id="one",One
        https://live.example.com/one.m3u8
        #EXTINF:-1 tvg-id="two",Two
        https://live.example.com/two.ts
    """.trimIndent()

    @Before
    fun setUp() {
        server.start()
        repository = PlaylistRepository(OkHttpClient(), folder.newFolder("playlist"), Dispatchers.Unconfined, maxBytes = 4_096)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun url(path: String = "/list.m3u") = server.url(path).toString()

    @Test
    fun `imports a playlist and caches it for the next launch`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))

        val imported = repository.import(url())

        assertTrue(imported is PlaylistLoad.Loaded)
        assertEquals(listOf("One", "Two"), (imported as PlaylistLoad.Loaded).playlist.channels.map { it.name })
        val cached = repository.loadCached(url())
        assertEquals(imported.playlist.channels, (cached as PlaylistLoad.Loaded).playlist.channels)
    }

    @Test
    fun `nothing cached before the first import`() = runTest {
        assertNull(repository.loadCached(url()))
    }

    @Test
    fun `rejects invalid urls without a request`() = runTest {
        assertEquals(PlaylistLoad.Failed(PlaylistError.InvalidUrl), repository.import("ftp://lists.example.com/a.m3u"))
        assertEquals(PlaylistLoad.Failed(PlaylistError.InvalidUrl), repository.import("not a url"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `maps http errors`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(PlaylistLoad.Failed(PlaylistError.Http(404)), repository.import(url()))
    }

    @Test
    fun `rejects bodies over the size limit by declared length`() = runTest {
        server.enqueue(MockResponse().setBody("#EXTM3U\n" + "#".repeat(10_000)))
        assertEquals(PlaylistLoad.Failed(PlaylistError.TooLarge), repository.import(url()))
    }

    @Test
    fun `rejects bodies over the size limit while streaming`() = runTest {
        server.enqueue(MockResponse().setChunkedBody(Buffer().writeUtf8("#".repeat(10_000)), 512))
        assertEquals(PlaylistLoad.Failed(PlaylistError.TooLarge), repository.import(url()))
    }

    @Test
    fun `a playlist without playable channels is an error and keeps the previous cache`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url())
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Unsupported scheme\nrtmp://live.example.com/app\n"))

        assertEquals(PlaylistLoad.Failed(PlaylistError.NoChannels), repository.import(url()))
        assertEquals(2, (repository.loadCached(url()) as PlaylistLoad.Loaded).playlist.size)
    }

    @Test
    fun `an imported hls stream becomes a single channel`() = runTest {
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg0.ts\n"))
        val streamUrl = url("/live/stream.m3u8")

        val result = repository.import(streamUrl) as PlaylistLoad.Loaded

        assertEquals(listOf(streamUrl), result.playlist.channels.map { it.streamUrl })
    }

    @Test
    fun `connection failures map to network errors`() = runTest {
        val unreachable = url()
        server.shutdown()
        assertEquals(PlaylistLoad.Failed(PlaylistError.Network), repository.import(unreachable))
    }

    @Test
    fun `failed downloads leave no temporary file`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        repository.import(url())
        val leftovers = folder.root.walk().filter { it.isFile }.toList()
        assertFalse(leftovers.any { it.name.endsWith(".download") })
    }

    @Test
    fun `built in playlists may allow extra schemes`() = runTest {
        val text = "#EXTINF:-1,Pattern\nasset:///testmode/pattern.ts\n"
        val result = repository.loadBuiltIn({ text.byteInputStream() }, StreamUrls.NETWORK_SCHEMES + "asset")
        assertEquals(1, (result as PlaylistLoad.Loaded).playlist.size)
    }

    private fun xtreamAccount() = XtreamAccount(server.url("/").toString().trimEnd('/'), "viewer", "s3cret")

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `imports an xtream account and caches its channels without the sign-in`() = runTest {
        server.enqueue(json("""{"user_info": {"auth": 1, "status": "Active", "allowed_output_formats": ["ts"]}}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(json("""[{"num": 4, "name": "Seven", "stream_id": 7}]"""))

        val imported = repository.importXtream(xtreamAccount()) as PlaylistLoad.Loaded

        assertEquals(XtreamOutput.TS, imported.xtreamOutput)
        assertNull(imported.xtreamAlternate)
        assertEquals(listOf("xtream:///live/7"), imported.playlist.channels.map { it.streamUrl })
        assertEquals(imported.playlist.channels, (repository.loadCachedXtream(xtreamAccount()) as PlaylistLoad.Loaded).playlist.channels)
        assertFalse(folder.root.walk().filter { it.isFile }.any { it.readText().contains("s3cret") })
    }

    @Test
    fun `an xtream import reports the second format the account declared`() = runTest {
        server.enqueue(json("""{"user_info": {"auth": 1, "status": "Active", "allowed_output_formats": ["ts", "m3u8"]}}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(json("""[{"num": 4, "name": "Seven", "stream_id": 7}]"""))

        val imported = repository.importXtream(xtreamAccount()) as PlaylistLoad.Loaded

        assertEquals(XtreamOutput.HLS, imported.xtreamOutput)
        assertEquals(XtreamOutput.TS, imported.xtreamAlternate)
    }

    @Test
    fun `a refused xtream sign-in keeps the previous cache`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url())
        server.enqueue(json("""{"user_info": {"auth": 0}}"""))

        assertEquals(PlaylistLoad.Failed(PlaylistError.InvalidCredentials), repository.importXtream(xtreamAccount()))
        assertEquals(2, (repository.loadCached(url()) as PlaylistLoad.Loaded).playlist.size)
    }

    @Test
    fun `each source keeps its own cache`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Solo\nhttps://live.example.com/solo.ts\n"))
        repository.import(url("/a.m3u"))
        repository.import(url("/b.m3u"))

        assertEquals(2, (repository.loadCached(url("/a.m3u")) as PlaylistLoad.Loaded).playlist.size)
        assertEquals(1, (repository.loadCached(url("/b.m3u")) as PlaylistLoad.Loaded).playlist.size)
    }

    @Test
    fun `an xtream cache belongs to its account`() = runTest {
        server.enqueue(json("""{"user_info": {"auth": 1, "status": "Active"}}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(json("""[{"num": 4, "name": "Seven", "stream_id": 7}]"""))
        repository.importXtream(xtreamAccount())

        assertNull(repository.loadCachedXtream(xtreamAccount().copy(username = "someone-else")))
        assertNull(repository.loadCached(url()))
    }

    @Test
    fun `a cache written before caches were kept per source is still read`() = runTest {
        File(folder.root, "playlist/playlist.m3u").writeText(twoChannels)

        assertEquals(2, (repository.loadCached(url()) as PlaylistLoad.Loaded).playlist.size)
    }

    @Test
    fun `retaining one source deletes the caches of the others`() = runTest {
        File(folder.root, "playlist/playlist.m3u").writeText(twoChannels)
        server.enqueue(MockResponse().setBody(twoChannels))
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url("/a.m3u"))
        repository.import(url("/b.m3u"))

        repository.retainOnly(PlaylistRepository.sourceIdOf(url("/b.m3u")))

        assertNull(repository.loadCached(url("/a.m3u")))
        assertEquals(2, (repository.loadCached(url("/b.m3u")) as PlaylistLoad.Loaded).playlist.size)
        assertEquals(1, folder.root.walk().count { it.isFile })
    }

    @Test
    fun `a cache named by source id is found again after the source's address changes`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url("/old.m3u"), cacheId = "remote:src1")

        assertEquals(2, (repository.loadCached(url("/new.m3u"), cacheId = "remote:src1") as PlaylistLoad.Loaded).playlist.size)
        assertNull(repository.loadCached(url("/new.m3u")))
    }

    @Test
    fun `a cache named by source id never falls back to the single cache of earlier versions`() = runTest {
        File(folder.root, "playlist/playlist.m3u").writeText(twoChannels)

        assertNull(repository.loadCached(url(), cacheId = "remote:src1"))
    }

    @Test
    fun `delete all removes every cached playlist`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url("/a.m3u"), cacheId = "remote:a")
        repository.import(url("/b.m3u"), cacheId = "remote:b")

        repository.deleteAll()

        assertNull(repository.loadCached(url("/a.m3u"), cacheId = "remote:a"))
        assertEquals(0, folder.root.walk().count { it.isFile })
    }

    @Test
    fun `cache file names do not reveal the source address`() = runTest {
        server.enqueue(MockResponse().setBody(twoChannels))
        repository.import(url("/secret-list.m3u"))

        assertFalse(folder.root.walk().any { "secret" in it.name })
    }

    @Test
    fun `an m3u playlist cannot use xtream stream placeholders`() = runTest {
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Placeholder\nxtream:///live/1\n"))

        assertEquals(PlaylistLoad.Failed(PlaylistError.NoChannels), repository.import(url()))
    }
}
