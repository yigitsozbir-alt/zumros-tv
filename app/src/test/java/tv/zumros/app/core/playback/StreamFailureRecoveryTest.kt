package tv.zumros.app.core.playback

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * K4: what the server said decides the recovery. A busy server is waited for, a refusal is
 * not hammered, a stream that is gone is not asked for again, and a connection the server
 * dropped after the channel played is reconnected like a live stream that ended. Always
 * within the channel's own addresses.
 */
class StreamFailureRecoveryTest {

    private val factory = FakePlaybackEngineFactory()
    private val policy = RecoveryPolicy()

    private val backup = StreamAlternative(url = "https://backup.example.com/nova1.ts", type = StreamType.PROGRESSIVE)

    private fun nova1(vararg alternatives: StreamAlternative) = PlaybackRequest(
        id = NOVA1,
        url = PRIMARY,
        type = StreamType.PROGRESSIVE,
        alternatives = alternatives.toList(),
    )

    private fun TestScope.controller(): PlayerController =
        PlayerController(factory, backgroundScope, recovery = policy, clock = { testScheduler.currentTime }).also {
            it.start()
            it.setVideoOutput(Any())
        }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val loaded get() = factory.current.loads.map { it.url }
    private fun PlayerController.status() = state.value.status

    private fun http(status: Int, retryAfterMs: Long? = null) =
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS, StreamFailure(httpStatus = status, retryAfterMs = retryAfterMs))

    private fun dropped() =
        factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED, StreamFailure(connectionDropped = true))

    // --- a busy server ---

    @Test
    fun `a busy server is asked again only after the wait it asked for`() = runTest {
        val controller = controller()
        controller.play(nova1())

        http(503, retryAfterMs = 12_000)
        wait(11_999)
        assertEquals(1, loaded.size)
        wait(1)

        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
        assertTrue(controller.state.value.recovering)
    }

    @Test
    fun `a busy server that names no wait is given a few seconds, not the quick network retry`() = runTest {
        val controller = controller()
        controller.play(nova1())

        http(429)
        wait(policy.retryDelaysMs.first())
        assertEquals(1, loaded.size)
        wait(PlaybackErrors.BUSY_WAIT_DEFAULT_MS)

        assertEquals(2, loaded.size)
    }

    @Test
    fun `a server that stays busy is given up on, and the error says it is busy`() = runTest {
        val controller = controller()
        controller.play(nova1())

        repeat(10) {
            http(503)
            wait(PlaybackErrors.BUSY_WAIT_MAX_MS)
        }

        assertEquals(PlaybackStatus.Failed(PlaybackError.SERVER_BUSY, triedAddresses = 1), controller.status())
        assertEquals(1 + policy.retryDelaysMs.size, loaded.size)
    }

    @Test
    fun `the next address of a busy server is not asked for before the wait either`() = runTest {
        controller().play(nova1(backup))

        http(503, retryAfterMs = 10_000)
        wait(10_000)
        http(503, retryAfterMs = 10_000)
        wait(9_999)
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
        wait(1)

        assertEquals(listOf(PRIMARY, PRIMARY, backup.url), loaded)
    }

    // --- a refusal ---

    @Test
    fun `a refusal is asked again once, after a longer pause, then the channel's next address`() = runTest {
        controller().play(nova1(backup))

        http(403)
        wait(policy.accessDeniedDelayMs - 1)
        assertEquals(1, loaded.size)
        wait(1)
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
        http(403)
        wait(policy.accessDeniedDelayMs)

        assertEquals(listOf(PRIMARY, PRIMARY, backup.url), loaded)
    }

    @Test
    fun `a lasting refusal on the only address shows as refused after a single retry`() = runTest {
        val controller = controller()
        controller.play(nova1())

        repeat(5) {
            http(403)
            wait(policy.accessDeniedDelayMs)
        }

        assertEquals(PlaybackStatus.Failed(PlaybackError.ACCESS_DENIED, triedAddresses = 1), controller.status())
        assertEquals(2, loaded.size)
    }

    // --- a stream that is gone ---

    @Test
    fun `a stream that is gone moves straight to the channel's next address`() = runTest {
        controller().play(nova1(backup))

        http(404)
        wait(policy.switchDelayMs)

        assertEquals(listOf(PRIMARY, backup.url), loaded)
    }

    @Test
    fun `a stream that is gone on the only address fails without asking again`() = runTest {
        val controller = controller()
        controller.play(nova1())

        http(410)
        wait(60_000)

        assertEquals(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE, triedAddresses = 1), controller.status())
        assertEquals(1, loaded.size)
    }

    // --- a dropped connection ---

    @Test
    fun `a connection dropped while playing is reconnected like a live ending, up to six times`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()

        repeat(policy.liveEndReconnects) {
            dropped()
            wait(policy.retryDelaysMs.last())
            factory.events.onReady()
        }
        assertEquals(1 + policy.liveEndReconnects, loaded.size)
        assertFalse(controller.status() is PlaybackStatus.Failed)

        dropped()
        wait(10 * 60_000)

        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 1), controller.status())
        assertEquals(1 + policy.liveEndReconnects, loaded.size)
    }

    @Test
    fun `drops and live endings share one limit`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()

        repeat(policy.liveEndReconnects) { n ->
            if (n % 2 == 0) dropped() else factory.events.onEnded(live = true)
            wait(policy.retryDelaysMs.last())
            factory.events.onReady()
        }
        dropped()
        wait(10 * 60_000)

        assertTrue(controller.status() is PlaybackStatus.Failed)
        assertEquals(1 + policy.liveEndReconnects, loaded.size)
    }

    @Test
    fun `a connection dropped before the channel played is an ordinary network retry`() = runTest {
        val controller = controller()
        controller.play(nova1(backup))

        dropped()
        wait(policy.retryDelaysMs.first())
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
        dropped()
        wait(policy.switchDelayMs)

        assertEquals(listOf(PRIMARY, PRIMARY, backup.url), loaded)
    }

    private companion object {
        const val NOVA1 = "id:nova1.example"
        const val PRIMARY = "http://live.example.com/nova1.ts"
    }
}
