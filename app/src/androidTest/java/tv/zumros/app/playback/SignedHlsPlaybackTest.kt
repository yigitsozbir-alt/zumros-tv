package tv.zumros.app.playback

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.net.HttpClients
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackRequest
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.playback.PlayerController
import tv.zumros.app.core.playback.SignResult
import tv.zumros.app.core.playback.StreamAlternative
import tv.zumros.app.core.playback.StreamSigner
import tv.zumros.app.core.playback.StreamType
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The real Media3 player on an address a broadcaster signs, from a local stand-in for its CDN
 * that refuses (403) every request without a valid signature and writes the signature into
 * every address of its playlists, as a CDN that carries its token does. It plays the debug
 * build's synthetic 1080p stream. It shows how Media3 and the controller handle such an
 * address on an emulator; whether a real broadcaster's CDN works this way only the device shows.
 */
@RunWith(AndroidJUnit4::class)
class SignedHlsPlaybackTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val server = MockWebServer()
    private val requested = CopyOnWriteArrayList<RecordedRequest>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: PlayerController

    @Volatile
    private var validSignatures = setOf(FIRST)

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = cdn(request)
        }
        server.start()
    }

    @After
    fun tearDown() {
        if (::controller.isInitialized) instrumentation.runOnMainSync { controller.stop() }
        scope.cancel()
        server.shutdown()
    }

    @Test
    fun aSignedAddressPlaysAndEveryRequestItLeadsToCarriesTheSignature() {
        val signer = ScriptedSigner(SignResult.Signed(signed(FIRST), fresh = true))

        play(signer)
        awaitStatus { it == PlaybackStatus.Playing }

        assertEquals(1, signer.asked.size)
        val paths = requested.map { it.requestUrl!!.encodedPath }
        assertTrue(paths.containsAll(listOf(MASTER, VARIANT)))
        assertTrue(paths.any { it.endsWith(".ts") })
        assertTrue(requested.all { it.requestUrl!!.queryParameter("st") == FIRST })
    }

    @Test
    fun anExpiredSignatureIsSignedAnewAndTheChannelPlaysOn() {
        validSignatures = setOf(SECOND)
        val signer = ScriptedSigner(
            SignResult.Signed(signed(FIRST), fresh = false),
            SignResult.Signed(signed(SECOND), fresh = true),
        )

        play(signer)
        awaitStatus { it == PlaybackStatus.Playing }

        assertEquals(2, signer.asked.size)
        assertEquals(1, signer.forgotten.size)
        assertTrue(requested.any { it.requestUrl!!.encodedPath.endsWith(".ts") && it.requestUrl!!.queryParameter("st") == SECOND })
    }

    @Test
    fun aFreshSignatureTheStreamRefusesIsShownAsRefusedWithoutAskingAgain() {
        validSignatures = emptySet()
        val signer = ScriptedSigner(SignResult.Signed(signed(FIRST), fresh = true))

        play(signer)
        awaitStatus { it is PlaybackStatus.Failed }

        val failed = controller.state.value.status as PlaybackStatus.Failed
        assertEquals("sign.stream.http.403", failed.detail)
        assertEquals(1, signer.asked.size)
    }

    private fun play(signer: StreamSigner) {
        val tuning = PlaybackTuning.forDevice(memoryClassMb = MEMORY_CLASS_MB, isLowRamDevice = false)
        val stream = HttpClients(OkHttpClient()).stream
        val factory = PlaybackEngineFactory { events, seed -> ExoPlaybackEngine(context, stream, tuning, seed, events) }
        instrumentation.runOnMainSync {
            controller = PlayerController(factory, scope, signer = signer)
            controller.start()
            controller.play(
                PlaybackRequest(
                    id = "id:signed",
                    url = METADATA,
                    type = StreamType.infer(METADATA),
                    tokenUrl = TOKEN_SERVICE,
                ),
            )
        }
    }

    private fun awaitStatus(matches: (PlaybackStatus) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (!matches(controller.state.value.status)) {
            check(SystemClock.uptimeMillis() < deadline) { "Still ${controller.state.value.status} after $TIMEOUT_MS ms" }
            Thread.sleep(POLL_MS)
        }
    }

    private fun signed(signature: String) = server.url(MASTER).newBuilder()
        .addQueryParameter("ce", "3")
        .addQueryParameter("app", "test-app")
        .addQueryParameter("e", EXPIRY)
        .addQueryParameter("st", signature)
        .build()
        .toString()

    private fun cdn(request: RecordedRequest): MockResponse {
        requested += request
        val url = request.requestUrl ?: return MockResponse().setResponseCode(HTTP_BAD_REQUEST)
        val signature = url.queryParameter("st")
        if (signature == null || signature !in validSignatures) return MockResponse().setResponseCode(HTTP_FORBIDDEN)
        val query = "e=$EXPIRY&st=$signature&sid=session-1&app=test-app&ce=3"
        return when (url.encodedPath) {
            MASTER -> hlsPlaylist("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nchannel_1080p.m3u8?$query\n")
            VARIANT -> hlsPlaylist(
                asset("index.m3u8").lineSequence().joinToString("\n") { line ->
                    if (line.endsWith(".ts")) "$line?$query" else line
                },
            )
            else -> {
                val segment = url.encodedPath.removePrefix("/live/")
                if (segment in SEGMENTS) {
                    MockResponse().setHeader("Content-Type", "video/mp2t").setBody(Buffer().write(assetBytes(segment)))
                } else {
                    MockResponse().setResponseCode(HTTP_NOT_FOUND)
                }
            }
        }
    }

    private fun hlsPlaylist(text: String) =
        MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(text)

    private fun assetBytes(name: String): ByteArray = context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }

    private fun asset(name: String): String = String(assetBytes(name), Charsets.UTF_8)

    /** Answers in order and records what it was asked, as a broadcaster's services would be asked. */
    private class ScriptedSigner(vararg answers: SignResult) : StreamSigner {
        private val answers = ArrayDeque(answers.toList())
        val asked = CopyOnWriteArrayList<StreamAlternative>()
        val forgotten = CopyOnWriteArrayList<StreamAlternative>()

        override suspend fun sign(address: StreamAlternative): SignResult {
            asked += address
            return answers.removeFirst()
        }

        override fun forget(address: StreamAlternative) {
            forgotten += address
        }
    }

    private companion object {
        const val METADATA = "https://player.example.com/getvideo/channel"
        const val TOKEN_SERVICE = "https://token.example.com/secure?123456"
        const val MASTER = "/live/channel.m3u8"
        const val VARIANT = "/live/channel_1080p.m3u8"
        const val ASSET_DIR = "testmode/hls1080"
        val SEGMENTS = setOf("seg0.ts", "seg1.ts", "seg2.ts")
        const val FIRST = "c2lnbmF0dXJlLTE"
        const val SECOND = "c2lnbmF0dXJlLTI"
        const val EXPIRY = "1800043200"
        const val MEMORY_CLASS_MB = 256
        const val TIMEOUT_MS = 45_000L
        const val POLL_MS = 50L
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
    }
}
