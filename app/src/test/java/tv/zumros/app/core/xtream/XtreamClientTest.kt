package tv.zumros.app.core.xtream

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tv.zumros.app.core.playlist.M3uParseResult
import tv.zumros.app.core.playlist.M3uParser
import tv.zumros.app.core.playlist.PlaylistError
import java.io.StringReader
import java.io.StringWriter

class XtreamClientTest {

    private val server = MockWebServer()
    private val responses = mutableMapOf<String, MockResponse>()
    private val now = 1_800_000_000_000L
    private val client = XtreamClient(OkHttpClient(), clock = { now })

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.requestUrl?.queryParameter("action") ?: "sign-in"
                return responses[action] ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private val account get() = XtreamAccount(server.url("/").toString().trimEnd('/'), "viewer", "s3cret")

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun signIn(userInfo: String) {
        responses["sign-in"] = json("""{"user_info": $userInfo, "server_info": {"url": "tv.example.com", "port": "8080"}}""")
    }

    private fun activeAccount(formats: String = """["m3u8", "ts"]""") =
        signIn("""{"username": "viewer", "auth": 1, "status": "Active", "exp_date": "1900000000", "allowed_output_formats": $formats}""")

    private fun write(maxBytes: Long = 1_000_000): Pair<XtreamResult, String> {
        val out = StringWriter()
        return client.writeChannels(account, out, maxBytes) to out.toString()
    }

    private fun failure(maxBytes: Long = 1_000_000): PlaylistError? = (write(maxBytes).first as? XtreamResult.Failed)?.error

    @Test
    fun `signs in and writes the live channels as a playlist without the sign-in`() {
        activeAccount()
        responses["get_live_categories"] = json("""[{"category_id": "1", "category_name": "News"}, {"category_id": 2, "category_name": "Sport"}]""")
        responses["get_live_streams"] = json(
            """[
              {"num": 1, "name": "News One", "stream_type": "live", "stream_id": 101, "stream_icon": "https://img.example.com/101.png", "category_id": "1"},
              {"num": "2", "name": "Sport \"Two\"\nHD", "stream_id": "102", "stream_icon": "", "category_id": "2", "category_ids": [2]},
              {"num": 3, "name": "No id"},
              {"num": null, "name": "Free", "stream_id": 103, "category_id": "9"}
            ]""",
        )

        val (result, text) = write()

        assertEquals(XtreamResult.Written(channels = 3, output = XtreamOutput.HLS, alternateOutput = XtreamOutput.TS), result)
        assertFalse("the cache must not hold the password", text.contains("s3cret"))
        assertFalse(text.contains("viewer"))
        val parsed = M3uParser(XtreamPlaylist.SCHEMES).parse(StringReader(text)) as M3uParseResult.ChannelList
        val channels = parsed.playlist.channels
        assertEquals(listOf("News One", "Sport 'Two' HD", "Free"), channels.map { it.name })
        assertEquals(listOf("xtream:///live/101", "xtream:///live/102", "xtream:///live/103"), channels.map { it.streamUrl })
        assertEquals(listOf("News", "Sport", null), channels.map { it.group })
        assertEquals(listOf(1, 2, null), channels.map { it.chno })
        assertEquals(listOf("https://img.example.com/101.png", null, null), channels.map { it.logoUrl })
    }

    @Test
    fun `every request goes to player_api with the encoded sign-in`() {
        activeAccount()
        responses["get_live_streams"] = json("""[{"name": "A", "stream_id": 1}]""")

        write()

        val first = server.takeRequest()
        assertEquals("/player_api.php", first.requestUrl?.encodedPath)
        assertEquals("viewer", first.requestUrl?.queryParameter("username"))
        assertEquals("s3cret", first.requestUrl?.queryParameter("password"))
    }

    @Test
    fun `transport stream output is used unless hls is allowed`() {
        activeAccount(formats = """["ts", "rtmp"]""")
        responses["get_live_streams"] = json("""[{"name": "A", "stream_id": 1}]""")

        assertEquals(XtreamResult.Written(1, XtreamOutput.TS), write().first)
    }

    @Test
    fun `a single declared format leaves no alternate`() {
        activeAccount(formats = """["m3u8"]""")
        responses["get_live_streams"] = json("""[{"name": "A", "stream_id": 1}]""")

        assertEquals(XtreamResult.Written(1, XtreamOutput.HLS), write().first)
    }

    @Test
    fun `a missing category list is not fatal`() {
        activeAccount()
        responses["get_live_streams"] = json("""[{"name": "A", "stream_id": 1, "category_id": "1"}]""")

        val (result, text) = write()

        assertEquals(XtreamResult.Written(1, XtreamOutput.HLS, XtreamOutput.TS), result)
        assertFalse(text.contains("group-title"))
    }

    @Test
    fun `a refused sign-in is reported as wrong credentials`() {
        signIn("""{"auth": 0}""")
        assertEquals(PlaylistError.InvalidCredentials, failure())

        signIn("[]")
        assertEquals(PlaylistError.InvalidCredentials, failure())

        responses["sign-in"] = MockResponse().setResponseCode(401)
        assertEquals(PlaylistError.InvalidCredentials, failure())
    }

    @Test
    fun `expired and disabled accounts are reported as such`() {
        signIn("""{"auth": "1", "status": "Expired"}""")
        assertEquals(PlaylistError.AccountExpired, failure())

        signIn("""{"auth": 1, "status": "Active", "exp_date": "1700000000"}""")
        assertEquals(PlaylistError.AccountExpired, failure())

        signIn("""{"auth": 1, "status": "Banned"}""")
        assertEquals(PlaylistError.AccountDisabled, failure())
    }

    @Test
    fun `a server that does not speak the xtream api is reported`() {
        responses["sign-in"] = MockResponse().setBody("<html><body>Welcome</body></html>")
        assertEquals(PlaylistError.NotXtream, failure())

        responses["sign-in"] = json("""{"status": "ok"}""")
        assertEquals(PlaylistError.NotXtream, failure())

        activeAccount()
        responses["get_live_streams"] = json("""{"error": "nope"}""")
        assertEquals(PlaylistError.NotXtream, failure())
    }

    @Test
    fun `http and network failures are mapped`() {
        responses["sign-in"] = MockResponse().setResponseCode(503)
        assertEquals(PlaylistError.Http(503), failure())

        val unreachable = account
        server.shutdown()
        val result = client.writeChannels(unreachable, StringWriter(), maxBytes = 1_000)
        assertEquals(XtreamResult.Failed(PlaylistError.Network), result)
    }

    @Test
    fun `an empty answer to the sign-in is not taken for a channel list`() {
        responses["sign-in"] = MockResponse().setBody("")
        assertEquals(PlaylistError.NotXtream, failure())
    }

    @Test
    fun `a channel list over the size limit is rejected`() {
        activeAccount()
        val streams = (1..200).joinToString(",", "[", "]") { """{"name": "Channel $it", "stream_id": $it}""" }
        responses["get_live_streams"] = json(streams)

        assertEquals(PlaylistError.TooLarge, failure(maxBytes = 2_000))
    }

    @Test
    fun `an account without live channels is reported`() {
        activeAccount()
        responses["get_live_streams"] = json("[]")

        assertEquals(PlaylistError.NoChannels, failure())
    }

    @Test
    fun `the expiry check uses whole seconds`() {
        signIn("""{"auth": 1, "status": "Active", "exp_date": "${now / 1000 + 60}"}""")
        responses["get_live_streams"] = json("""[{"name": "A", "stream_id": 1}]""")

        assertTrue(write().first is XtreamResult.Written)
    }
}
