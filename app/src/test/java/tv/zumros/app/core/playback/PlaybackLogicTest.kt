package tv.zumros.app.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTypeTest {

    @Test
    fun `infers the type from the path extension, ignoring the query`() {
        assertEquals(StreamType.HLS, StreamType.infer("https://live.example.com/a/index.m3u8?token=x"))
        assertEquals(StreamType.HLS, StreamType.infer("https://live.example.com/a/LIST.M3U"))
        assertEquals(StreamType.PROGRESSIVE, StreamType.infer("http://live.example.com/a/stream.ts"))
        assertEquals(StreamType.PROGRESSIVE, StreamType.infer("asset:///testmode/pattern.ts"))
        assertEquals(StreamType.UNSUPPORTED, StreamType.infer("https://live.example.com/a/manifest.mpd"))
        assertEquals(StreamType.UNSUPPORTED, StreamType.infer("https://live.example.com/a.ism/Manifest"))
        assertEquals(StreamType.UNKNOWN, StreamType.infer("http://live.example.com:8080/live/123"))
        assertEquals(StreamType.UNKNOWN, StreamType.infer("http://exa mple.com/x.m3u8"))
    }
}

class PlaybackErrorsTest {

    private fun classify(code: Int, type: StreamType = StreamType.HLS, triedHls: Boolean = false) =
        PlaybackErrors.classify(code, type, triedHls)

    @Test
    fun `maps each error family to an action`() {
        assertEquals(ErrorAction.RecoverAtLiveEdge, classify(MediaErrorCodes.BEHIND_LIVE_WINDOW))
        assertEquals(ErrorAction.RetryNetwork, classify(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED))
        assertEquals(ErrorAction.RetryNetwork, classify(MediaErrorCodes.IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals(ErrorAction.Fail(PlaybackError.CHANNEL_UNAVAILABLE), classify(MediaErrorCodes.IO_BAD_HTTP_STATUS))
        assertEquals(ErrorAction.Fail(PlaybackError.CHANNEL_UNAVAILABLE), classify(MediaErrorCodes.IO_FILE_NOT_FOUND))
        assertEquals(ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM), classify(MediaErrorCodes.DECODER_INIT_FAILED))
        assertEquals(ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM), classify(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED))
        assertEquals(ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM), classify(MediaErrorCodes.PARSING_MANIFEST_MALFORMED))
        assertEquals(ErrorAction.Fail(PlaybackError.PROTECTED_STREAM), classify(6004))
        assertEquals(ErrorAction.Fail(PlaybackError.PLAYBACK_FAILED), classify(MediaErrorCodes.UNSPECIFIED))
    }

    @Test
    fun `an unrecognised container falls back to hls only for unknown types and only once`() {
        val code = MediaErrorCodes.PARSING_CONTAINER_UNSUPPORTED
        assertEquals(ErrorAction.TryAsHls, classify(code, StreamType.UNKNOWN))
        assertEquals(ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM), classify(code, StreamType.UNKNOWN, triedHls = true))
        assertEquals(ErrorAction.Fail(PlaybackError.UNSUPPORTED_STREAM), classify(code, StreamType.PROGRESSIVE))
    }
}

class PlaybackTuningTest {

    private fun assertValidForLoadControl(tuning: PlaybackTuning) {
        assertTrue(tuning.bufferForPlaybackMs <= tuning.minBufferMs)
        assertTrue(tuning.bufferForPlaybackAfterRebufferMs <= tuning.minBufferMs)
        assertTrue(tuning.minBufferMs <= tuning.maxBufferMs)
        assertTrue(tuning.targetBufferBytes > 0)
    }

    @Test
    fun `byte cap is a quarter of the heap within bounds`() {
        val mib = 1024 * 1024
        assertEquals(48 * mib, PlaybackTuning.forDevice(192, isLowRamDevice = false).targetBufferBytes)
        assertEquals(16 * mib, PlaybackTuning.forDevice(32, isLowRamDevice = false).targetBufferBytes)
        assertEquals(64 * mib, PlaybackTuning.forDevice(512, isLowRamDevice = false).targetBufferBytes)
    }

    @Test
    fun `low ram devices get a smaller buffer`() {
        val normal = PlaybackTuning.forDevice(192, isLowRamDevice = false)
        val low = PlaybackTuning.forDevice(192, isLowRamDevice = true)
        assertTrue(low.targetBufferBytes < normal.targetBufferBytes)
        assertTrue(low.maxBufferMs < normal.maxBufferMs)
    }

    @Test
    fun `every configuration satisfies load control invariants`() {
        for (memoryClass in listOf(0, 16, 64, 128, 192, 256, 512, 1024)) {
            assertValidForLoadControl(PlaybackTuning.forDevice(memoryClass, isLowRamDevice = false))
            assertValidForLoadControl(PlaybackTuning.forDevice(memoryClass, isLowRamDevice = true))
        }
    }
}

class CodecOrderingTest {

    @Test
    fun `hardware decoders come first and keep their order`() {
        val decoders = listOf("c2.android.avc" to false, "OMX.hw.a" to true, "c2.sw.b" to false, "c2.hw.c" to true)
        val ordered = hardwareFirst(decoders) { it.second }.map { it.first }
        assertEquals(listOf("OMX.hw.a", "c2.hw.c", "c2.android.avc", "c2.sw.b"), ordered)
    }
}

class PlaybackMetricsTest {

    private var now = 0L
    private val lines = mutableListOf<String>()
    private fun metrics(processStart: Long? = 0) = PlaybackMetrics({ now }, processStart, { lines += it })

    @Test
    fun `startup is measured only when the last channel is resumed at launch`() {
        val resumed = metrics()
        resumed.expectStartupFrame()
        now = 2_400
        resumed.onFirstFrame("#1")
        assertEquals(2_400L, resumed.snapshot.value.startupToFirstFrameMs)

        val imported = metrics()
        now = 30_000
        imported.onFirstFrame("#1")
        assertNull(imported.snapshot.value.startupToFirstFrameMs)
    }

    @Test
    fun `switch latency runs from the last request to the first frame`() {
        val metrics = metrics(processStart = null)
        listOf(1_000L, 3_000L, 2_000L).forEachIndexed { i, latency ->
            now = i * 10_000L
            metrics.onSwitchRequested()
            now += latency
            metrics.onFirstFrame("#$i")
        }
        val snapshot = metrics.snapshot.value
        assertEquals(2_000L, snapshot.lastSwitchMs)
        assertEquals(2_000L, snapshot.medianSwitchMs)
        assertEquals(3, snapshot.switchSampleCount)
    }

    @Test
    fun `a first frame without a pending switch is not a sample`() {
        val metrics = metrics(processStart = null)
        metrics.onFirstFrame("#1")
        assertNull(metrics.snapshot.value.lastSwitchMs)
    }

    @Test
    fun `counts rebuffers, dropped frames and errors`() {
        val metrics = metrics()
        metrics.onRebufferStarted()
        metrics.onRebufferStarted()
        now = 700
        metrics.onRebufferEnded()
        metrics.onDroppedFrames(3)
        metrics.onDroppedFrames(0)
        metrics.onDroppedFrames(2)
        metrics.onError(PlaybackError.NO_CONNECTION, MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)

        val snapshot = metrics.snapshot.value
        assertEquals(1, snapshot.rebufferCount)
        assertEquals(700L, snapshot.rebufferTotalMs)
        assertEquals(5L, snapshot.droppedFrames)
        assertEquals(1, snapshot.errorCount)
    }

    @Test
    fun `log lines never contain urls`() {
        val metrics = metrics()
        metrics.expectStartupFrame()
        metrics.onSwitchRequested()
        metrics.onFirstFrame("#7 News")
        metrics.onDecoderInitialized("c2.vendor.avc.decoder")
        metrics.onVideoFormatChanged(1920, 1080, 6_000_000)
        metrics.onError(PlaybackError.CHANNEL_UNAVAILABLE, MediaErrorCodes.IO_BAD_HTTP_STATUS)
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.none { "://" in it })
    }
}
