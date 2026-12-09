package tv.zumros.app.core.playback

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live-stream health: a live stream that ends (R10), falling behind the live window (R4),
 * repeated short stalls (K3) and a frozen picture while playback goes on (K6). Each is
 * bounded, and none ever leaves the channel: only its own addresses are loaded.
 */
class LiveRecoveryTest {

    private val factory = FakePlaybackEngineFactory()
    private val policy = RecoveryPolicy()

    private val backup = StreamAlternative(url = "https://backup.example.com/nova1.m3u8", type = StreamType.HLS)

    private fun nova1(vararg alternatives: StreamAlternative) = PlaybackRequest(
        id = NOVA1,
        url = PRIMARY,
        type = StreamType.HLS,
        alternatives = alternatives.toList(),
    )

    private fun TestScope.controller(recovery: RecoveryPolicy = policy): PlayerController =
        PlayerController(factory, backgroundScope, recovery = recovery, clock = { testScheduler.currentTime }).also {
            it.start()
            it.setVideoOutput(SURFACE)
        }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val loaded get() = factory.current.loads.map { it.url }
    private fun PlayerController.status() = state.value.status

    private fun ready() = factory.events.onReady()
    private fun liveEnded() = factory.events.onEnded(live = true)
    private fun behindLiveWindow() = factory.events.onError(MediaErrorCodes.BEHIND_LIVE_WINDOW)

    /** Plays, with the picture moving. */
    private fun playing() {
        ready()
        factory.events.onPlayingChanged(true)
        factory.frames()
    }

    private fun TestScope.shortStall() {
        factory.events.onBuffering()
        wait(2_000)
        ready()
    }

    /** A live ending, then the reconnect after its pause, playing again. */
    private fun TestScope.liveEndingAndReconnect(controller: PlayerController) {
        liveEnded()
        wait(policy.retryDelaysMs.last())
        if (controller.status() !is PlaybackStatus.Failed) ready()
    }

    // --- R10: a live stream that ends ---

    @Test
    fun `a live stream that ends is reconnected to the same address, up to six times`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()

        repeat(policy.liveEndReconnects) { liveEndingAndReconnect(controller) }

        assertEquals(List(1 + policy.liveEndReconnects) { PRIMARY }, loaded)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
        assertEquals(NOVA1, controller.state.value.request?.id)
    }

    @Test
    fun `live reconnects wait one, two, then four seconds`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()

        liveEnded()
        assertTrue(controller.state.value.recovering)
        wait(999)
        assertEquals(1, loaded.size)
        wait(1)
        assertEquals(2, loaded.size)
        ready()

        liveEnded()
        wait(1_999)
        assertEquals(2, loaded.size)
        wait(1)
        assertEquals(3, loaded.size)
        ready()

        liveEnded()
        wait(3_999)
        assertEquals(3, loaded.size)
        wait(1)
        assertEquals(4, loaded.size)
    }

    @Test
    fun `the seventh live ending within ten minutes moves to the same channel's next address`() = runTest {
        val controller = controller()
        val states = mutableListOf<PlaybackState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.state.toList(states) }
        controller.play(nova1(backup))
        ready()
        repeat(policy.liveEndReconnects) { liveEndingAndReconnect(controller) }

        liveEnded()
        wait(policy.switchDelayMs)

        assertEquals(List(1 + policy.liveEndReconnects) { PRIMARY } + backup.url, loaded)
        assertTrue(states.all { it.request == null || it.request.id == NOVA1 })
    }

    @Test
    fun `with no other address, a live stream that keeps ending is shown as ended, not reconnected forever`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()
        repeat(policy.liveEndReconnects) { liveEndingAndReconnect(controller) }

        liveEnded()
        wait(10 * 60_000)

        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 1), controller.status())
        assertEquals(1 + policy.liveEndReconnects, loaded.size)
    }

    @Test
    fun `live endings more than ten minutes apart keep being reconnected`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()

        repeat(20) {
            wait(2 * 60_000)
            liveEndingAndReconnect(controller)
        }

        assertEquals(21, loaded.size)
        assertTrue(loaded.all { it == PRIMARY })
        assertTrue(controller.status() !is PlaybackStatus.Failed)
    }

    @Test
    fun `a stream with a known end keeps the one-retry rule`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()
        factory.events.onEnded(live = false)
        wait(policy.retryDelaysMs[0])
        ready()

        factory.events.onEnded(live = false)

        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 1), controller.status())
        assertEquals(2, loaded.size)
    }

    // --- R4: behind the live window ---

    @Test
    fun `falling behind the live window is recovered at the live edge up to three times a minute`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        ready()

        repeat(policy.liveEdgeRecoveries) {
            behindLiveWindow()
            ready()
        }

        assertEquals(policy.liveEdgeRecoveries, factory.current.liveEdgeReloads)
        assertEquals(listOf(PRIMARY), loaded)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
    }

    @Test
    fun `a fourth fall within a minute ends the live-edge loop and moves to the same channel's next address`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        ready()
        repeat(policy.liveEdgeRecoveries) {
            behindLiveWindow()
            ready()
        }

        behindLiveWindow()
        wait(policy.switchDelayMs)

        assertEquals(policy.liveEdgeRecoveries, factory.current.liveEdgeReloads)
        assertEquals(listOf(PRIMARY, backup.url), loaded)
    }

    @Test
    fun `on the only address, a fourth fall within a minute shows the error instead of looping`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()
        repeat(policy.liveEdgeRecoveries) {
            behindLiveWindow()
            ready()
        }

        behindLiveWindow()
        wait(10 * 60_000)

        assertEquals(PlaybackStatus.Failed(PlaybackError.UNSTABLE_CONNECTION, triedAddresses = 1), controller.status())
        assertEquals(policy.liveEdgeRecoveries, factory.current.liveEdgeReloads)
        assertEquals(listOf(PRIMARY), loaded)
    }

    @Test
    fun `falls more than a minute apart keep being recovered at the live edge`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()

        repeat(10) {
            wait(61_000)
            behindLiveWindow()
            ready()
        }

        assertEquals(10, factory.current.liveEdgeReloads)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
    }

    // --- K3: short stalls ---

    @Test
    fun `three short stalls within a minute switch to the same channel's next address`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        ready()
        shortStall()
        wait(5_000)
        shortStall()
        wait(5_000)
        assertEquals(listOf(PRIMARY), loaded)

        factory.events.onBuffering()
        wait(policy.switchDelayMs)

        assertEquals(listOf(PRIMARY, backup.url), loaded)
        assertEquals(NOVA1, controller.state.value.request?.id)
    }

    @Test
    fun `with a single address, three short stalls show an unstable-connection warning and nothing restarts`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()

        repeat(3) {
            shortStall()
            wait(5_000)
        }

        assertTrue(controller.state.value.unstable)
        assertFalse(controller.state.value.recovering)
        assertEquals(PlaybackStatus.Playing, controller.status())
        assertEquals(listOf(PRIMARY), loaded)
        assertEquals(0, factory.current.stops)
    }

    @Test
    fun `the unstable-connection warning clears after stable playback`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()
        repeat(3) { shortStall() }
        assertTrue(controller.state.value.unstable)

        wait(policy.stableAfterMs)

        assertFalse(controller.state.value.unstable)
    }

    @Test
    fun `two stalls a minute are never unstable`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        ready()

        repeat(8) {
            shortStall()
            wait(33_000)
        }

        assertFalse(controller.state.value.unstable)
        assertEquals(listOf(PRIMARY), loaded)
    }

    @Test
    fun `the buffering of a reconnect is not a short stall`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        ready()

        repeat(3) {
            liveEnded()
            wait(policy.retryDelaysMs.last())
            factory.events.onBuffering()
            ready()
        }
        wait(policy.switchDelayMs)

        assertEquals(List(4) { PRIMARY }, loaded)
        assertFalse(controller.state.value.unstable)
        assertFalse(controller.state.value.recovering)
    }

    // --- K6: a frozen picture while playback goes on ---

    @Test
    fun `a picture that stops for five seconds while playback goes on is reloaded on the same address`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))
        playing()

        wait(policy.frozenVideoMs - 1)
        assertEquals(1, loaded.size)
        wait(1)
        assertTrue(controller.state.value.recovering)
        wait(policy.retryDelaysMs[0])

        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
    }

    @Test
    fun `frames that keep coming keep the frozen-picture watchdog quiet`() = runTest {
        val controller = controller()
        controller.play(nova1())
        playing()

        repeat(60) {
            wait(1_000)
            factory.frames()
        }

        assertEquals(1, loaded.size)
        assertFalse(controller.state.value.recovering)
    }

    @Test
    fun `a still-image channel, a frame every few seconds, is never taken for a frozen picture`() = runTest {
        val controller = controller()
        controller.play(nova1())
        ready()
        factory.events.onPlayingChanged(true)

        repeat(10) {
            factory.frames(count = 1, elapsedMs = 4_000)
            wait(4_000)
        }
        wait(60_000)

        assertEquals(1, loaded.size)
        assertEquals(PlaybackStatus.Playing, controller.status())
    }

    @Test
    fun `no frozen-picture alarm while paused, while buffering, or without a surface`() = runTest {
        val controller = controller(policy.copy(stallTimeoutMs = 0))
        controller.play(nova1())

        playing()
        factory.events.onPlayingChanged(false)
        wait(60_000)

        factory.events.onPlayingChanged(true)
        factory.frames()
        factory.events.onBuffering()
        wait(60_000)

        ready()
        factory.frames()
        controller.clearVideoOutput(SURFACE)
        wait(60_000)

        assertEquals(1, loaded.size)
    }

    @Test
    fun `frame reports of an earlier load do not arm the watchdog for the current one`() = runTest {
        val controller = controller()
        controller.play(nova1())
        val earlier = factory.current.loads.last().load
        controller.play(nova1())
        ready()
        factory.events.onPlayingChanged(true)

        factory.events.onVideoFramesRendered(earlier, 25, 1_000)
        wait(60_000)

        assertEquals(2, loaded.size)
        assertFalse(controller.state.value.recovering)
    }

    @Test
    fun `a fourth frozen picture within ten minutes moves to the same channel's next address`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))

        repeat(policy.frozenRecoveries) {
            playing()
            wait(policy.frozenVideoMs + policy.retryDelaysMs.last())
        }
        assertEquals(List(1 + policy.frozenRecoveries) { PRIMARY }, loaded)
        playing()
        wait(policy.frozenVideoMs + policy.switchDelayMs)

        assertEquals(List(1 + policy.frozenRecoveries) { PRIMARY } + backup.url, loaded)
    }

    @Test
    fun `a picture that stays frozen on the only address is reported as frozen, apart from network errors`() = runTest {
        val controller = controller()
        controller.play(nova1())

        repeat(policy.frozenRecoveries + 1) {
            playing()
            wait(policy.frozenVideoMs + policy.retryDelaysMs.last())
        }

        assertEquals(PlaybackStatus.Failed(PlaybackError.VIDEO_FROZEN, triedAddresses = 1), controller.status())
        assertEquals(1 + policy.frozenRecoveries, loaded.size)
    }

    private companion object {
        const val NOVA1 = "id:nova1.example"
        const val PRIMARY = "https://live.example.com/nova1.m3u8"
        val SURFACE = Any()
    }
}
