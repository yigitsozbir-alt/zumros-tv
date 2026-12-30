package tv.zumros.app.core.playback

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControllerTest {

    private val factory = FakePlaybackEngineFactory()

    private fun request(n: Int, type: StreamType = StreamType.HLS, loop: Boolean = false) =
        PlaybackRequest(id = "ch$n", url = "https://live.example.com/$n.m3u8", type = type, loop = loop, logLabel = "#$n")

    private fun TestScope.controller(metrics: PlaybackMetrics? = null) =
        PlayerController(factory, backgroundScope, metrics)

    @Test
    fun `requests and sources never print their address, which may hold a sign-in`() {
        val url = "http://tv.example.com/live/viewer/s3cret/11.ts"
        val request = PlaybackRequest(id = "url:xtream:///live/11", url = url, type = StreamType.PROGRESSIVE, logLabel = "#1")
        val source = PlaybackSource(url, StreamType.PROGRESSIVE, loop = false)

        assertFalse(request.toString().contains("s3cret"))
        assertFalse(source.toString().contains("s3cret"))
        assertFalse(PlaybackState(request = request).toString().contains("s3cret"))
    }

    @Test
    fun `channel switches reuse the single engine`() = runTest {
        val controller = controller()
        controller.start()

        controller.play(request(1))
        controller.play(request(2))
        controller.play(request(3))

        assertEquals(1, factory.engines.size)
        assertEquals(
            listOf("https://live.example.com/1.m3u8", "https://live.example.com/2.m3u8", "https://live.example.com/3.m3u8"),
            factory.current.loads.map { it.url },
        )
    }

    @Test
    fun `a request made before start is loaded when the engine starts`() = runTest {
        val controller = controller()
        controller.play(request(1))
        assertTrue(factory.engines.isEmpty())

        controller.start()

        assertEquals(listOf("https://live.example.com/1.m3u8"), factory.current.loads.map { it.url })
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
    }

    @Test
    fun `stop releases the engine and start resumes the channel on a fresh one`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onReady()

        controller.stop()

        assertTrue(factory.engines[0].released)
        assertFalse(controller.isStarted)
        assertEquals(PlaybackStatus.Idle, controller.state.value.status)

        controller.start()
        assertEquals(2, factory.engines.size)
        assertEquals(listOf("https://live.example.com/1.m3u8"), factory.engines[1].loads.map { it.url })
    }

    @Test
    fun `start twice does not create a second engine`() = runTest {
        val controller = controller()
        controller.start()
        controller.start()
        assertEquals(1, factory.engines.size)
    }

    @Test
    fun `status follows preparing, playing, and rebuffering`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))

        factory.events.onBuffering()
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
        factory.events.onBuffering()
        assertEquals(PlaybackStatus.Buffering, controller.state.value.status)
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
    }

    @Test
    fun `network errors retry with backoff and then fail`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        val engine = factory.current

        for ((attempt, delayMs) in listOf(1_000L, 2_000L, 4_000L).withIndex()) {
            factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
            assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
            advanceTimeBy(delayMs - 1)
            runCurrent()
            assertEquals(attempt + 1, engine.loads.size)
            advanceTimeBy(2)
            runCurrent()
            assertEquals(attempt + 2, engine.loads.size)
        }

        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_TIMEOUT)
        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION), controller.state.value.status)
    }

    @Test
    fun `a successful reconnect resets the retry budget`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))

        repeat(2) {
            factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
            advanceTimeBy(10_000)
            runCurrent()
        }
        factory.events.onReady()
        repeat(3) {
            factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
            advanceTimeBy(10_000)
            runCurrent()
        }

        assertTrue(controller.state.value.status !is PlaybackStatus.Failed)
    }

    @Test
    fun `switching channel cancels a pending network retry`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)

        controller.play(request(2))
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(listOf(1, 2).map { "https://live.example.com/$it.m3u8" }, factory.current.loads.map { it.url })
    }

    @Test
    fun `extension-less urls try progressive first and then hls once`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1, type = StreamType.UNKNOWN))

        factory.events.onError(MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED)
        factory.events.onError(MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED)

        assertEquals(listOf(StreamType.PROGRESSIVE, StreamType.HLS), factory.current.loads.map { it.type })
        assertEquals(PlaybackStatus.Failed(PlaybackError.UNSUPPORTED_STREAM), controller.state.value.status)
    }

    @Test
    fun `falling behind the live window reloads at the live edge without failing`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onReady()

        factory.events.onError(MediaErrorCodes.BEHIND_LIVE_WINDOW)

        assertEquals(1, factory.current.liveEdgeReloads)
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)
    }

    @Test
    fun `unsupported stream types fail without touching the engine`() = runTest {
        val controller = controller()
        controller.start()

        controller.play(request(1, type = StreamType.UNSUPPORTED))

        assertTrue(factory.current.loads.isEmpty())
        assertEquals(PlaybackStatus.Failed(PlaybackError.UNSUPPORTED_STREAM), controller.state.value.status)
    }

    @Test
    fun `http errors are retried once, then fail as channel unavailable, and retry replays the channel`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))

        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
        advanceTimeBy(RecoveryPolicy().retryDelaysMs[0])
        runCurrent()
        assertEquals(2, factory.current.loads.size)
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        assertEquals(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE), controller.state.value.status)

        controller.retry()
        assertEquals(PlaybackStatus.Preparing, controller.state.value.status)
        assertEquals(3, factory.current.loads.size)
    }

    @Test
    fun `a live stream that ends is retried once and then reported, but a looping one is not`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1, loop = true))
        factory.events.onReady()
        factory.events.onEnded()
        assertEquals(PlaybackStatus.Playing, controller.state.value.status)

        controller.play(request(2))
        factory.events.onEnded()
        advanceTimeBy(RecoveryPolicy().retryDelaysMs[0])
        runCurrent()
        assertEquals(2, factory.current.loads.count { it.url == request(2).url })
        factory.events.onEnded()
        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED), controller.state.value.status)
    }

    @Test
    fun `video output reaches engines created later and is cleared on detach`() = runTest {
        val controller = controller()
        val surface = Any()
        controller.setVideoOutput(surface)

        controller.start()
        assertSame(surface, factory.current.outputs.single())

        controller.clearVideoOutput(surface)
        assertTrue(factory.current.outputs.isEmpty())
        controller.stop()
        controller.start()
        assertTrue(factory.current.outputs.isEmpty())
    }

    @Test
    fun `the player is quiet while the viewer speaks, an engine made meanwhile too`() = runTest {
        val controller = controller()
        controller.quiet(true)
        controller.start()
        assertTrue(factory.current.quiet)

        controller.stop()
        controller.quiet(false)
        controller.start()
        assertFalse(factory.current.quiet)
        controller.quiet(true)
        assertTrue(factory.current.quiet)
        controller.quiet(false)
        assertFalse(factory.current.quiet)
        assertTrue("it is never stopped for that", factory.current.stops == 0)
    }

    @Test
    fun `video aspect ratio accounts for pixel aspect`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))

        factory.events.onVideoSizeChanged(1440, 1080, 4f / 3f)

        assertEquals(16f / 9f, controller.state.value.videoAspectRatio!!, 0.001f)
    }

    @Test
    fun `a new channel keeps the previous aspect ratio until its own size arrives`() = runTest {
        val controller = controller()
        controller.start()
        assertNull(controller.state.value.videoAspectRatio)
        controller.play(request(1))
        factory.events.onVideoSizeChanged(1920, 1080, 1f)

        controller.play(request(2))
        assertEquals(16f / 9f, controller.state.value.videoAspectRatio!!, 0.001f)

        factory.events.onVideoSizeChanged(1440, 1080, 1f)
        assertEquals(4f / 3f, controller.state.value.videoAspectRatio!!, 0.001f)
    }

    @Test
    fun `bandwidth estimates are kept for the next session`() = runTest {
        val controller = controller()
        controller.start()
        factory.events.onBandwidthEstimate(12_000_000)
        assertEquals(12_000_000L, controller.latestBandwidthEstimate)
    }

    @Test
    fun `rebuffers and switch latency reach the metrics`() = runTest {
        var now = 0L
        val metrics = PlaybackMetrics(clock = { now }, processStartMs = null, log = {})
        val controller = controller(metrics)
        controller.start()

        metrics.onSwitchRequested()
        controller.play(request(1))
        now = 800
        factory.events.onReady()
        factory.firstFrame()
        factory.events.onBuffering()
        now = 1_300
        factory.events.onReady()

        val snapshot = metrics.snapshot.value
        assertEquals(800L, snapshot.lastSwitchMs)
        assertEquals(1, snapshot.rebufferCount)
        assertEquals(500L, snapshot.rebufferTotalMs)
    }

    @Test
    fun `per-channel request headers reach the engine, including on retries`() = runTest {
        val controller = controller()
        controller.start()
        val headers = mapOf("User-Agent" to "TestAgent/1.0", "Referer" to "https://portal.example.com/")

        controller.play(request(1).copy(headers = headers))
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
        advanceTimeBy(1_001)

        assertEquals(listOf(headers, headers), factory.current.loads.map { it.headers })
    }

    @Test
    fun `engines are seeded with the latest known bandwidth estimate`() = runTest {
        val controller = controller()
        controller.seedBandwidthEstimate(8_000_000)
        controller.start()
        assertEquals(8_000_000L, factory.seeds.last())

        factory.events.onBandwidthEstimate(12_000_000)
        controller.seedBandwidthEstimate(1_000)
        controller.stop()
        controller.start()

        assertEquals(12_000_000L, factory.seeds.last())
    }

    @Test
    fun `a DRM-protected channel fails as protected without loading`() = runTest {
        val controller = controller()
        controller.start()

        controller.play(request(1).copy(drmProtected = true))

        assertTrue(factory.current.loads.isEmpty())
        assertEquals(PlaybackStatus.Failed(PlaybackError.PROTECTED_STREAM), controller.state.value.status)
    }

    @Test
    fun `the first frame of the current load marks the channel as played`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onReady()
        assertFalse(controller.state.value.played)

        factory.firstFrame()

        assertTrue(controller.state.value.played)
        assertEquals("ch1", controller.state.value.request?.id)
    }

    @Test
    fun `a late first frame of the previous channel does not count for the channel tuned after it`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        val previous = factory.current.loads.last().load
        controller.play(request(2))

        factory.events.onFirstFrameRendered(previous)
        assertFalse(controller.state.value.played)

        factory.firstFrame()
        assertTrue(controller.state.value.played)
    }

    @Test
    fun `every load has its own id, a retry of the same address too`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
        advanceTimeBy(1_001)
        controller.play(request(2))

        val ids = factory.current.loads.map { it.load }
        assertEquals(3, ids.distinct().size)
    }

    @Test
    fun `a frame from a load that was given up does not count after the retry starts`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        val failed = factory.current.loads.last().load
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
        advanceTimeBy(1_001)

        factory.events.onFirstFrameRendered(failed)

        assertFalse(controller.state.value.played)
    }

    @Test
    fun `the played callback runs once per tune, at once, with the channel that played`() = runTest {
        val played = mutableListOf<String>()
        val controller = PlayerController(factory, backgroundScope, onPlayed = { played += it.id })
        controller.start()
        controller.play(request(1))
        factory.firstFrame()
        factory.firstFrame()
        controller.play(request(2))
        assertEquals(listOf("ch1"), played)

        factory.firstFrame()

        assertEquals(listOf("ch1", "ch2"), played)
    }

    @Test
    fun `tuning another channel starts it as not played`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.firstFrame()

        controller.play(request(2))

        assertFalse(controller.state.value.played)
    }

    @Test
    fun `a stream without video counts as played once its sound starts, a stream with video only at its first frame`() =
        runTest {
            val controller = controller()
            controller.start()
            controller.play(request(1))
            factory.events.onTracksChanged(hasVideo = false)
            assertFalse(controller.state.value.played)
            factory.events.onReady()
            assertTrue(controller.state.value.played)

            controller.play(request(2))
            factory.events.onTracksChanged(hasVideo = true)
            factory.events.onReady()
            assertFalse(controller.state.value.played)
        }

    @Test
    fun `clear stops the stream and forgets the channel, and start then plays nothing`() = runTest {
        val controller = controller()
        controller.start()
        controller.play(request(1))
        factory.events.onReady()

        controller.clear()

        assertEquals(1, factory.current.stops)
        assertEquals(PlaybackState(), controller.state.value)
        controller.stop()
        controller.start()
        assertTrue(factory.current.loads.isEmpty())
    }
}
