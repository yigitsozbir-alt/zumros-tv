package tv.zumros.app.core.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.playback.SigningFailure.Kind
import tv.zumros.app.core.playback.SigningFailure.Stage
import java.util.concurrent.TimeUnit

/**
 * The broadcaster's web-player flow against a local server: metadata, then a token for the
 * metadata's stream address. Every address and value here is made up; nothing reaches a real
 * broadcaster.
 */
class WebPlayerSignerTest {

    private val server = MockWebServer()
    private var now = NOW

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** The local server speaks plain http, so only these tests let the services use it. */
    private fun signer(client: OkHttpClient = OkHttpClient()) =
        WebPlayerSigner(client, userAgent = AGENT, wallClock = { now }, serviceSchemes = setOf("http", "https"))

    private fun address(headers: Map<String, String> = mapOf("Referer" to REFERER)) = StreamAlternative(
        url = server.url("/getvideo/site-id/video-id").toString(),
        type = StreamType.UNKNOWN,
        headers = headers,
        tokenUrl = server.url("/token/secure").toString() + "?123456",
    )

    private fun json(vararg members: Pair<String, Any?>) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(Json.write(mapOf(*members)))

    private fun metadata(videoUrl: String? = SOURCE, mobileUrl: String? = MOBILE_SOURCE) =
        json("success" to true, "IsGeoBlocked" to false, "VideoUrl" to videoUrl, "VideoMobileUrl" to mobileUrl)

    private fun token(url: String? = SIGNED) = json("Success" to true, "Url" to url)

    private fun signed(result: SignResult): SignResult.Signed {
        assertTrue("expected a signed address, got $result", result is SignResult.Signed)
        return result as SignResult.Signed
    }

    private fun failure(result: SignResult): SigningFailure {
        assertTrue("expected a failure, got $result", result is SignResult.Failed)
        return (result as SignResult.Failed).failure
    }

    private fun RecordedRequest.assertSentLikeThePlayerPage() {
        assertEquals("application/json", getHeader("Accept"))
        assertEquals(REFERER, getHeader("Referer"))
        assertEquals("https://www.example.com", getHeader("Origin"))
        assertEquals(AGENT, getHeader("User-Agent"))
    }

    @Test
    fun `the metadata's stream address is signed by the token service`() = runTest {
        server.enqueue(metadata())
        server.enqueue(token())

        val result = signed(signer().sign(address()))

        assertEquals(SIGNED, result.url)
        assertTrue(result.fresh)
        val metadataRequest = server.takeRequest()
        assertEquals("/getvideo/site-id/video-id", metadataRequest.requestUrl!!.encodedPath)
        metadataRequest.assertSentLikeThePlayerPage()
        val tokenRequest = server.takeRequest()
        assertEquals("/token/secure", tokenRequest.requestUrl!!.encodedPath)
        // The token service's own bare parameter first, then the whole unsigned address, encoded.
        assertEquals(
            "123456&url=https%3A%2F%2Fcdn.example.com%2Flive%2Fchannel.m3u8%3Fce%3D3%26app%3Dapp-id",
            tokenRequest.requestUrl!!.encodedQuery,
        )
        assertEquals(SOURCE, tokenRequest.requestUrl!!.queryParameter("url"))
        tokenRequest.assertSentLikeThePlayerPage()
    }

    @Test
    fun `the full-quality VideoUrl is preferred to VideoMobileUrl`() = runTest {
        server.enqueue(metadata(videoUrl = SOURCE, mobileUrl = MOBILE_SOURCE))
        server.enqueue(token())

        signer().sign(address())

        server.takeRequest()
        assertEquals(SOURCE, server.takeRequest().requestUrl!!.queryParameter("url"))
    }

    @Test
    fun `VideoMobileUrl is used when VideoUrl is missing`() = runTest {
        server.enqueue(metadata(videoUrl = null, mobileUrl = MOBILE_SOURCE))
        server.enqueue(token())

        signed(signer().sign(address()))

        server.takeRequest()
        assertEquals(MOBILE_SOURCE, server.takeRequest().requestUrl!!.queryParameter("url"))
    }

    @Test
    fun `a VideoUrl that is not an https HLS address is passed over`() = runTest {
        for (unusable in listOf("http://cdn.example.com/live/channel.m3u8", "https://cdn.example.com/live/channel.mp4", "not an address", "")) {
            server.enqueue(metadata(videoUrl = unusable, mobileUrl = MOBILE_SOURCE))
            server.enqueue(token())

            signed(signer().sign(address()))

            server.takeRequest()
            assertEquals(unusable, MOBILE_SOURCE, server.takeRequest().requestUrl!!.queryParameter("url"))
        }
    }

    @Test
    fun `without a usable stream address no token is asked for`() = runTest {
        server.enqueue(metadata(videoUrl = null, mobileUrl = null))

        assertEquals(SigningFailure(Stage.METADATA, Kind.NO_STREAM_ADDRESS), failure(signer().sign(address())))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a region block is reported without asking for a token`() = runTest {
        server.enqueue(json("success" to true, "IsGeoBlocked" to true, "VideoUrl" to SOURCE))

        assertEquals(SigningFailure(Stage.METADATA, Kind.REGION_BLOCKED), failure(signer().sign(address())))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `metadata that says it failed is reported as such`() = runTest {
        server.enqueue(json("success" to false, "VideoUrl" to SOURCE))

        assertEquals(SigningFailure(Stage.METADATA, Kind.NOT_SUCCESSFUL), failure(signer().sign(address())))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `field names are matched whatever their case`() = runTest {
        server.enqueue(json("Success" to true, "isGeoBlocked" to false, "videoUrl" to SOURCE))
        server.enqueue(json("success" to true, "url" to SIGNED))

        assertEquals(SIGNED, signed(signer().sign(address())).url)
    }

    @Test
    fun `an HTTP error of the metadata service is reported with its status`() = runTest {
        for (status in listOf(401, 403, 404, 410, 429, 500, 503)) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("{}"))

            assertEquals(SigningFailure(Stage.METADATA, Kind.HTTP, status), failure(signer().sign(address())))
        }
        assertEquals(7, server.requestCount)
    }

    @Test
    fun `an HTTP error of the token service is reported with its status`() = runTest {
        for (status in listOf(401, 403, 404, 500, 503)) {
            server.enqueue(metadata())
            server.enqueue(MockResponse().setResponseCode(status))

            assertEquals(SigningFailure(Stage.TOKEN, Kind.HTTP, status), failure(signer().sign(address())))
        }
    }

    @Test
    fun `an answer that is not JSON is told apart from an HTTP error`() = runTest {
        // A captive portal answers any address with its own page.
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html><body>Sign in to the Wi-Fi</body></html>"))
        assertEquals(SigningFailure(Stage.METADATA, Kind.INVALID_JSON), failure(signer().sign(address())))

        server.enqueue(metadata())
        server.enqueue(MockResponse().setBody("""{"Success": true, "Url": """))
        assertEquals(SigningFailure(Stage.TOKEN, Kind.INVALID_JSON), failure(signer().sign(address())))

        server.enqueue(MockResponse().setBody("""["not", "an", "object"]"""))
        assertEquals(SigningFailure(Stage.METADATA, Kind.INVALID_JSON), failure(signer().sign(address())))
    }

    @Test
    fun `an oversized answer is refused before or while it is read`() = runTest {
        val padding = "x".repeat(WebPlayerSigner.MAX_JSON_BYTES.toInt())
        server.enqueue(json("success" to true, "VideoUrl" to SOURCE, "padding" to padding))
        assertEquals(SigningFailure(Stage.METADATA, Kind.TOO_LARGE), failure(signer().sign(address())))

        server.enqueue(MockResponse().setChunkedBody(Json.write(mapOf("success" to true, "padding" to padding)), 1024))
        assertEquals(SigningFailure(Stage.METADATA, Kind.TOO_LARGE), failure(signer().sign(address())))
    }

    @Test
    fun `long fields of an answer within the size limit are read`() = runTest {
        server.enqueue(json("success" to true, "VideoUrl" to SOURCE, "Description" to "d".repeat(20_000)))
        server.enqueue(token())

        assertEquals(SIGNED, signed(signer().sign(address())).url)
    }

    @Test
    fun `a token the service refuses is reported as such`() = runTest {
        server.enqueue(metadata())
        server.enqueue(json("Success" to false, "Url" to null))

        assertEquals(SigningFailure(Stage.TOKEN, Kind.NOT_SUCCESSFUL), failure(signer().sign(address())))
    }

    @Test
    fun `a signed address that is missing, not https or not HLS is refused`() = runTest {
        for (url in listOf(null, "", "http://cdn.example.com/live/channel.m3u8?st=x", "https://cdn.example.com/live/channel.mp4?st=x", "garbage")) {
            server.enqueue(metadata())
            server.enqueue(token(url))

            assertEquals("$url", SigningFailure(Stage.TOKEN, Kind.INVALID_SIGNED_ADDRESS), failure(signer().sign(address())))
        }
    }

    @Test
    fun `a redirect of a service is followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/getvideo/moved"))
        server.enqueue(metadata())
        server.enqueue(token())

        assertEquals(SIGNED, signed(signer().sign(address())).url)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `a timeout is told apart from a dropped connection`() = runTest {
        // No silent second try on a new connection: each answer below is used once.
        val impatient = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertEquals(SigningFailure(Stage.METADATA, Kind.TIMEOUT), failure(signer(impatient).sign(address())))

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertEquals(SigningFailure(Stage.METADATA, Kind.NETWORK), failure(signer(impatient).sign(address())))

        server.enqueue(metadata())
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertEquals(SigningFailure(Stage.TOKEN, Kind.TIMEOUT), failure(signer(impatient).sign(address())))
    }

    @Test
    fun `a signed address is reused until shortly before it expires`() = runTest {
        val signer = signer()
        server.enqueue(metadata())
        server.enqueue(token())
        assertTrue(signed(signer.sign(address())).fresh)

        now += 11 * HOUR_MS
        val again = signed(signer.sign(address()))
        assertEquals(SIGNED, again.url)
        assertFalse(again.fresh)
        assertEquals(2, server.requestCount)

        now = EXPIRES_S * 1_000 - WebPlayerSigner.EXPIRY_MARGIN_MS
        server.enqueue(metadata())
        server.enqueue(token(SIGNED_LATER))
        val renewed = signed(signer.sign(address()))
        assertEquals(SIGNED_LATER, renewed.url)
        assertTrue(renewed.fresh)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `an address without a known expiry is reused only briefly`() = runTest {
        val signer = signer()
        val noExpiry = "https://cdn.example.com/live/channel.m3u8?st=test-signature"
        server.enqueue(metadata())
        server.enqueue(token(noExpiry))
        signer.sign(address())

        now += WebPlayerSigner.UNKNOWN_EXPIRY_REUSE_MS - 1
        assertFalse(signed(signer.sign(address())).fresh)

        now += 1
        server.enqueue(metadata())
        server.enqueue(token(noExpiry))
        assertTrue(signed(signer.sign(address())).fresh)
    }

    @Test
    fun `an expiry that has passed, or is implausibly far, is not trusted`() = runTest {
        val signer = signer()
        for (expires in listOf(NOW / 1_000 - 60, NOW / 1_000 + 30L * 24 * 3600, NOW * 1_000)) {
            server.enqueue(metadata())
            server.enqueue(token("https://cdn.example.com/live/channel.m3u8?e=$expires&st=x"))
            assertTrue(signed(signer.sign(address())).fresh)
            now += WebPlayerSigner.UNKNOWN_EXPIRY_REUSE_MS
        }
    }

    @Test
    fun `a forgotten address is signed again`() = runTest {
        val signer = signer()
        server.enqueue(metadata())
        server.enqueue(token())
        signer.sign(address())

        signer.forget(address())
        server.enqueue(metadata())
        server.enqueue(token(SIGNED_LATER))

        val renewed = signed(signer.sign(address()))
        assertEquals(SIGNED_LATER, renewed.url)
        assertTrue(renewed.fresh)
    }

    @Test
    fun `another channel's address is signed on its own`() = runTest {
        val signer = signer()
        server.enqueue(metadata())
        server.enqueue(token())
        signer.sign(address())

        val other = address().copy(url = server.url("/getvideo/site-id/other-video").toString())
        server.enqueue(metadata())
        server.enqueue(token(SIGNED_LATER))

        assertEquals(SIGNED_LATER, signed(signer.sign(other)).url)
        assertEquals(SIGNED, signed(signer.sign(address())).url)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `the playlist's own user agent is sent instead of the app's`() = runTest {
        server.enqueue(metadata())
        server.enqueue(token())

        signer().sign(address(mapOf("Referer" to "https://player.example.com:8443/watch?x=1", "User-Agent" to "PlaylistAgent/2")))

        val request = server.takeRequest()
        assertEquals("PlaylistAgent/2", request.getHeader("User-Agent"))
        assertEquals("https://player.example.com:8443", request.getHeader("Origin"))
    }

    @Test
    fun `without a referrer no origin is invented`() = runTest {
        server.enqueue(metadata())
        server.enqueue(token())

        signer().sign(address(headers = emptyMap()))

        val request = server.takeRequest()
        assertNull(request.getHeader("Referer"))
        assertNull(request.getHeader("Origin"))
    }

    @Test
    fun `cancelling the caller cancels the request in flight`() = runBlocking {
        server.enqueue(metadata().setHeadersDelay(3, TimeUnit.SECONDS))
        val client = OkHttpClient()
        val signer = signer(client)

        val job = launch(Dispatchers.Default) { signer.sign(address()) }
        server.takeRequest(5, TimeUnit.SECONDS)
        job.cancelAndJoin()

        withTimeout(2_000) {
            while (client.dispatcher.runningCallsCount() > 0) delay(10)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `by default the services are reached over https only`() = runTest {
        val asked = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            asked += chain.request().url.toString()
            error("no request may be sent")
        }.build()
        val signer = WebPlayerSigner(client, userAgent = AGENT, wallClock = { now })

        val plainMetadata = StreamAlternative("http://player.example.com/getvideo/a/b", StreamType.UNKNOWN, tokenUrl = "https://token.example.com/secure")
        assertEquals(SigningFailure(Stage.METADATA, Kind.INSECURE), failure(signer.sign(plainMetadata)))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `by default a token service on plain http is refused before it is asked`() = runTest {
        val asked = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            asked += request.url.encodedPath
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(Json.write(mapOf("success" to true, "VideoUrl" to SOURCE)).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val signer = WebPlayerSigner(client, userAgent = AGENT, wallClock = { now })

        val plainToken = StreamAlternative("https://player.example.com/getvideo/a/b", StreamType.UNKNOWN, tokenUrl = "http://token.example.com/secure")
        assertEquals(SigningFailure(Stage.TOKEN, Kind.INSECURE), failure(signer.sign(plainToken)))
        assertEquals(listOf("/getvideo/a/b"), asked)
    }

    @Test
    fun `by default a redirect away from https is refused`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(302)
                .message("Found")
                .header("Location", "http://player.example.com/getvideo/a/b")
                .body("".toResponseBody(null))
                .build()
        }.build()
        val signer = WebPlayerSigner(client, userAgent = AGENT, wallClock = { now })

        val secure = StreamAlternative("https://player.example.com/getvideo/a/b", StreamType.UNKNOWN, tokenUrl = "https://token.example.com/secure")
        assertEquals(SigningFailure(Stage.METADATA, Kind.INSECURE), failure(signer.sign(secure)))
    }

    @Test
    fun `failure codes name the service, the kind and the status, never an address`() {
        assertEquals("sign.metadata.http.404", SigningFailure(Stage.METADATA, Kind.HTTP, 404).code)
        assertEquals("sign.token.not_successful", SigningFailure(Stage.TOKEN, Kind.NOT_SUCCESSFUL).code)
        assertEquals("sign.metadata.region_blocked", SigningFailure(Stage.METADATA, Kind.REGION_BLOCKED).code)
        for (stage in Stage.entries) {
            for (kind in Kind.entries) {
                val code = SigningFailure(stage, kind, 503).code
                assertTrue(code, code.matches(Regex("[a-z0-9_.-]{1,64}")))
            }
        }
    }

    @Test
    fun `a signed address never shows in logs`() {
        val result = SignResult.Signed(SIGNED, fresh = true)
        assertFalse(result.toString().contains("cdn.example.com"))
        assertFalse(address().toString().contains("getvideo"))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val HOUR_MS = 3_600_000L
        const val EXPIRES_S = NOW / 1_000 + 12 * 3_600
        const val AGENT = "ZUMROS TV/test"
        const val REFERER = "https://www.example.com/live-page"
        const val SOURCE = "https://cdn.example.com/live/channel.m3u8?ce=3&app=app-id"
        const val MOBILE_SOURCE = "https://cdn.example.com/live/channel_mobile.m3u8?ce=3&app=app-id"
        const val SIGNED = "https://cdn.example.com/live/channel.m3u8?e=$EXPIRES_S&st=test-signature&sid=test-session&app=app-id&ce=3"
        const val SIGNED_LATER = "https://cdn.example.com/live/channel.m3u8?e=${EXPIRES_S + 3_600}&st=later-signature&sid=later-session&app=app-id&ce=3"
    }
}
