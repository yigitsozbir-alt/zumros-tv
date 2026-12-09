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

/** Recovery switches between addresses of the channel being watched, and never to another channel. */
class StreamRecoveryTest {

    private val factory = FakePlaybackEngineFactory()
    private val policy = RecoveryPolicy()

    private fun backup(n: Int, drmProtected: Boolean = false) =
        StreamAlternative(url = "https://backup$n.example.com/nova1.m3u8", type = StreamType.HLS, drmProtected = drmProtected)

    private fun nova1(vararg alternatives: StreamAlternative) = PlaybackRequest(
        id = NOVA1,
        url = PRIMARY,
        type = StreamType.HLS,
        logLabel = "#1",
        alternatives = alternatives.toList(),
    )

    private val otherChannel = PlaybackRequest(id = "id:other", url = "https://other.example.com/live.m3u8", type = StreamType.HLS)

    private fun TestScope.controller(recovery: RecoveryPolicy = policy): PlayerController =
        PlayerController(factory, backgroundScope, recovery = recovery).also { it.start() }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val loaded get() = factory.current.loads.map { it.url }
    private fun PlayerController.status() = state.value.status

    private fun networkError() = factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)

    private fun ended() = factory.events.onEnded()

    @Test
    fun `a failing address is retried once, then the same channel's next address is loaded`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1), backup(2)))

        networkError()
        wait(policy.retryDelaysMs[0])
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)

        networkError()
        assertTrue(controller.state.value.recovering)
        wait(policy.switchDelayMs)
        assertEquals(listOf(PRIMARY, PRIMARY, backup(1).url), loaded)
        assertEquals(NOVA1, controller.state.value.request!!.id)
        assertEquals(2, controller.state.value.address)
        assertEquals(3, controller.state.value.addresses)

        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.status())
        assertFalse(controller.state.value.recovering)
    }

    @Test
    fun `recovery only ever loads the channel's own addresses and never changes channel`() = runTest {
        val controller = controller()
        val states = mutableListOf<PlaybackState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.state.toList(states) }
        controller.play(nova1(backup(1), backup(2)))

        repeat(20) {
            networkError()
            wait(60_000)
        }

        val own = setOf(PRIMARY, backup(1).url, backup(2).url)
        assertTrue(loaded.isNotEmpty() && loaded.all { it in own })
        assertTrue(states.all { it.request == null || it.request.id == NOVA1 })
    }

    @Test
    fun `when every address fails, recovery stops, says how many were tried, and Retry starts over`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))

        networkError()
        wait(policy.retryDelaysMs[0])
        networkError()
        wait(policy.switchDelayMs)
        // The last address left keeps the full retry budget a single-address channel always had.
        for (delayMs in policy.retryDelaysMs) {
            networkError()
            wait(delayMs)
        }
        networkError()

        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 2), controller.status())
        val attempts = loaded.size
        wait(10 * 60_000)
        assertEquals(attempts, loaded.size)

        controller.retry()
        assertEquals(PRIMARY, loaded.last())
        assertEquals(PlaybackStatus.Preparing, controller.status())
    }

    @Test
    fun `addresses that cannot play are skipped without a retry`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1, drmProtected = true), backup(2), backup(3)))

        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.retryDelaysMs[0])
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.switchDelayMs * 2)
        assertEquals(listOf(PRIMARY, PRIMARY, backup(2).url), loaded)

        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        wait(policy.switchDelayMs)
        assertEquals(listOf(PRIMARY, PRIMARY, backup(2).url, backup(3).url), loaded)
    }

    @Test
    fun `no address is loaded before its pause is over`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.retryDelaysMs[0])
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)

        wait(policy.switchDelayMs - 1)
        assertEquals(2, loaded.size)
        wait(1)
        assertEquals(backup(1).url, loaded.last())
    }

    @Test
    fun `rebuffering longer than the stall timeout counts as a failure`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onReady()

        factory.events.onBuffering()
        wait(policy.stallTimeoutMs - 1)
        assertEquals(1, loaded.size)
        wait(1)
        assertEquals(PlaybackStatus.Buffering, controller.status())
        wait(policy.retryDelaysMs[0])
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
    }

    @Test
    fun `a start that never becomes ready counts as a failure`() = runTest {
        controller()
            .play(nova1(backup(1)))

        wait(policy.startTimeoutMs + policy.retryDelaysMs[0])

        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
    }

    @Test
    fun `short rebuffering does not trigger recovery`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onReady()

        factory.events.onBuffering()
        wait(policy.stallTimeoutMs / 2)
        factory.events.onReady()
        wait(10 * 60_000)

        assertEquals(listOf(PRIMARY), loaded)
        assertEquals(PlaybackStatus.Playing, controller.status())
    }

    @Test
    fun `the attempt limit stops a channel that keeps failing after brief playback`() = runTest {
        val controller = controller(policy.copy(maxAttempts = 4))
        controller.play(nova1(backup(1)))

        repeat(20) {
            if (controller.status() is PlaybackStatus.Failed) return@repeat
            factory.events.onReady()
            wait(5_000)
            networkError()
            wait(5_000)
        }

        assertTrue(controller.status() is PlaybackStatus.Failed)
        assertEquals(1 + 4, loaded.size)
    }

    @Test
    fun `stable playback ends the recovery episode and restores the full budget`() = runTest {
        val controller = controller(policy.copy(maxAttempts = 1))
        controller.play(nova1())
        networkError()
        wait(policy.retryDelaysMs[0])
        factory.events.onReady()

        wait(policy.stableAfterMs)
        networkError()
        wait(policy.retryDelaysMs[0])

        assertEquals(3, loaded.size)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
    }

    @Test
    fun `an ended stream gets one retry of the same address after the first retry pause`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()

        ended()
        assertTrue(controller.state.value.recovering)
        assertEquals(PlaybackStatus.Buffering, controller.status())
        wait(policy.retryDelaysMs[0] - 1)
        assertEquals(listOf(PRIMARY), loaded)
        wait(1)

        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
        assertEquals(NOVA1, controller.state.value.request!!.id)
    }

    @Test
    fun `an ended stream that plays again and ends again is reported at once, without another load`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        factory.events.onReady()

        ended()

        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 1), controller.status())
        assertFalse(controller.state.value.recovering)
        wait(10 * 60_000)
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
    }

    @Test
    fun `stable playback does not give an ended stream a second retry`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        factory.events.onReady()
        wait(policy.stableAfterMs * 4)

        ended()

        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 1), controller.status())
        assertEquals(2, loaded.size)
    }

    @Test
    fun `after its ended retry, the stream still recovers from network errors as before`() = runTest {
        val controller = controller(policy.copy(maxAttempts = 3))
        controller.play(nova1())
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        factory.events.onReady()

        networkError()
        wait(policy.retryDelaysMs[0])
        assertEquals(3, loaded.size)
        factory.events.onReady()
        // A reconnect still restores the network retries of the last address; the attempt limit still applies.
        networkError()
        wait(policy.retryDelaysMs[0])
        assertEquals(4, loaded.size)
        factory.events.onReady()
        networkError()

        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 1), controller.status())
        assertEquals(4, loaded.size)
    }

    @Test
    fun `each of the channel's addresses gets one ended retry, then the error is shown on the same channel`() = runTest {
        val controller = controller()
        val states = mutableListOf<PlaybackState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.state.toList(states) }
        controller.play(nova1(backup(1)))

        repeat(10) {
            if (controller.status() is PlaybackStatus.Failed) return@repeat
            factory.events.onReady()
            ended()
            wait(policy.switchDelayMs + policy.retryDelaysMs.last())
        }

        assertEquals(listOf(PRIMARY, PRIMARY, backup(1).url, backup(1).url), loaded)
        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 2), controller.status())
        assertTrue(states.all { it.request == null || it.request.id == NOVA1 })
    }

    @Test
    fun `the attempt limit also caps ended-stream recovery`() = runTest {
        val controller = controller(policy.copy(maxAttempts = 1))
        controller.play(nova1(backup(1)))
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        factory.events.onReady()

        ended()

        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 1), controller.status())
        assertEquals(listOf(PRIMARY, PRIMARY), loaded)
    }

    @Test
    fun `Retry, or tuning the channel again, gives an ended stream a fresh retry`() = runTest {
        val controller = controller()
        controller.play(nova1())
        repeat(2) {
            factory.events.onReady()
            ended()
            wait(policy.retryDelaysMs[0])
        }
        assertTrue(controller.status() is PlaybackStatus.Failed)

        controller.retry()
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        assertEquals(4, loaded.size)
        assertTrue(controller.status() !is PlaybackStatus.Failed)

        controller.play(otherChannel)
        controller.play(nova1())
        factory.events.onReady()
        ended()
        wait(policy.retryDelaysMs[0])
        assertEquals(listOf(PRIMARY, PRIMARY, PRIMARY, PRIMARY, otherChannel.url, PRIMARY, PRIMARY), loaded)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
    }

    @Test
    fun `addresses that each play past the stable time and then end are not loaded again, and the error follows`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))

        repeat(12) {
            if (controller.status() is PlaybackStatus.Failed) return@repeat
            factory.events.onReady()
            wait(policy.stableAfterMs + 1_000)
            ended()
            wait(policy.switchDelayMs + policy.retryDelaysMs.last())
        }

        assertEquals(listOf(PRIMARY, PRIMARY, backup(1).url, backup(1).url), loaded)
        assertEquals(PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, triedAddresses = 2), controller.status())
    }

    @Test
    fun `stable playback restores the playing address's retries but never brings back an address recovery left`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1), backup(2)))

        // The channel's own address fails and is left for the first backup, which plays well.
        networkError()
        wait(policy.retryDelaysMs[0])
        networkError()
        wait(policy.switchDelayMs)
        factory.events.onReady()
        wait(policy.stableAfterMs * 2)

        // The first backup fails later: it gets its retry again, then the second backup.
        networkError()
        wait(policy.retryDelaysMs[0])
        assertEquals(backup(1).url, loaded.last())
        networkError()
        wait(policy.switchDelayMs)
        assertEquals(backup(2).url, loaded.last())
        factory.events.onReady()
        wait(policy.stableAfterMs * 2)

        // The last address left keeps its full retries, and then the channel fails.
        repeat(policy.retryDelaysMs.size + 1) {
            networkError()
            wait(policy.retryDelaysMs.last())
        }

        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 3), controller.status())
        assertEquals(listOf(PRIMARY, PRIMARY), loaded.filter { it == PRIMARY })
        assertEquals(2, loaded.count { it == backup(1).url })
    }

    @Test
    fun `alternatives that arrive during recovery do not bring back an address it already left`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        wait(policy.switchDelayMs)
        assertEquals(backup(1).url, loaded.last())

        assertTrue(controller.updateAlternatives(nova1(backup(1), backup(2))))
        assertEquals(3, controller.state.value.addresses)
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        wait(policy.switchDelayMs)
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)

        assertEquals(listOf(PRIMARY, backup(1).url, backup(2).url), loaded)
        assertEquals(PlaybackStatus.Failed(PlaybackError.UNSUPPORTED_STREAM, triedAddresses = 3), controller.status())
    }

    @Test
    fun `a load abandoned at the start timeout is stopped, and its late ready does not count for the next address`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        wait(policy.startTimeoutMs)
        assertEquals(1, factory.current.stops)
        wait(policy.retryDelaysMs[0])
        wait(policy.startTimeoutMs)
        assertEquals(2, factory.current.stops)

        // The abandoned load answers during the pause before the backup is loaded.
        factory.events.onReady()
        assertTrue(controller.state.value.recovering)
        assertTrue(controller.status() != PlaybackStatus.Playing)

        wait(policy.switchDelayMs)
        assertEquals(listOf(PRIMARY, PRIMARY, backup(1).url), loaded)
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.status())

        // The backup never played before it was loaded, so it is remembered only now, after it did.
        controller.play(otherChannel)
        controller.play(nova1(backup(1)))
        assertEquals(backup(1).url, loaded.last())
    }

    @Test
    fun `a late ready from an abandoned load does not make the next address remembered`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        wait(policy.startTimeoutMs)
        wait(policy.retryDelaysMs[0])
        wait(policy.startTimeoutMs)
        factory.events.onReady()

        controller.play(otherChannel)
        controller.play(nova1(backup(1)))

        assertEquals(PRIMARY, loaded.last())
    }

    @Test
    fun `a late error from an abandoned load does not use up the next address's retry`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        wait(policy.startTimeoutMs)
        wait(policy.retryDelaysMs[0])
        wait(policy.startTimeoutMs)

        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        factory.events.onBuffering()
        wait(policy.switchDelayMs)
        assertEquals(backup(1).url, loaded.last())

        // The backup's own first error still gets its retry.
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        assertTrue(controller.status() !is PlaybackStatus.Failed)
        wait(policy.retryDelaysMs[0])
        assertEquals(listOf(PRIMARY, PRIMARY, backup(1).url, backup(1).url), loaded)
    }

    @Test
    fun `when the last attempt times out, the load is stopped and nothing it reports later starts playback`() = runTest {
        val controller = controller(policy.copy(retryDelaysMs = listOf(1_000)))
        controller.play(nova1())
        wait(policy.startTimeoutMs)
        wait(1_000)
        wait(policy.startTimeoutMs)
        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 1), controller.status())
        assertEquals(2, factory.current.stops)

        factory.events.onBuffering()
        factory.events.onReady()
        factory.events.onVideoSizeChanged(1280, 720, 1f)

        assertEquals(PlaybackStatus.Failed(PlaybackError.NO_CONNECTION, triedAddresses = 1), controller.status())
        assertEquals(2, loaded.size)
    }

    @Test
    fun `every failure that leaves a load stops it, and the next load is reported normally`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onReady()
        ended()
        assertEquals(1, factory.current.stops)
        wait(policy.retryDelaysMs[0])
        factory.events.onBuffering()
        factory.events.onReady()
        assertEquals(PlaybackStatus.Playing, controller.status())

        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        assertEquals(2, factory.current.stops)
    }

    @Test
    fun `an address that worked is tried first for the rest of the session, without changing the channel`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.retryDelaysMs[0])
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.switchDelayMs)
        factory.events.onReady()

        controller.play(otherChannel)
        controller.play(nova1(backup(1)))

        assertEquals(backup(1).url, loaded.last())
        assertEquals(2, controller.state.value.address)
        assertEquals(PRIMARY, controller.state.value.request!!.url)

        // If the remembered address fails, the playlist's own address is next.
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.retryDelaysMs[0])
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.switchDelayMs)
        assertEquals(PRIMARY, loaded.last())
    }

    @Test
    fun `a remembered address lasts only as long as the controller`() = runTest {
        val first = controller()
        first.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        wait(policy.switchDelayMs)
        factory.events.onReady()
        first.stop()

        val next = PlayerController(factory, backgroundScope)
        next.start()
        next.play(nova1(backup(1)))

        assertEquals(PRIMARY, loaded.single())
    }

    @Test
    fun `alternatives that arrive later are added without reloading the playing address`() = runTest {
        val controller = controller()
        controller.play(nova1())
        factory.events.onReady()

        assertTrue(controller.updateAlternatives(nova1(backup(1))))
        assertEquals(1, loaded.size)
        assertEquals(2, controller.state.value.addresses)

        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.retryDelaysMs[0])
        factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
        wait(policy.switchDelayMs)
        assertEquals(backup(1).url, loaded.last())
    }

    @Test
    fun `alternatives for another channel, or without the playing address, are refused`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)
        wait(policy.switchDelayMs)

        assertFalse(controller.updateAlternatives(otherChannel.copy(alternatives = listOf(backup(1)))))
        assertFalse(controller.updateAlternatives(nova1(backup(2))))
        assertEquals(NOVA1, controller.state.value.request!!.id)
        assertEquals(backup(1).url, loaded.last())
    }

    @Test
    fun `a new own address for the playing channel replaces the request, and a stopped controller plays it on start`() =
        runTest {
            val controller = controller()
            controller.play(nova1(backup(1)))
            factory.events.onReady()
            val moved = nova1(backup(1)).copy(url = "https://moved.example.com/nova1.m3u8")

            assertFalse(controller.updateAlternatives(moved))
            controller.replaceRequest(moved, restart = false)
            assertEquals(moved.url, loaded.last())

            controller.stop()
            val again = moved.copy(url = "https://again.example.com/nova1.m3u8")
            controller.replaceRequest(again, restart = false)
            controller.replaceRequest(otherChannel, restart = true)
            controller.start()

            assertEquals(again.url, loaded.single())
            assertEquals(NOVA1, controller.state.value.request!!.id)
        }

    @Test
    fun `changing channel cancels a pending recovery`() = runTest {
        val controller = controller()
        controller.play(nova1(backup(1)))
        factory.events.onError(MediaErrorCodes.DECODING_FORMAT_UNSUPPORTED)

        controller.play(otherChannel)
        wait(policy.switchDelayMs * 4)

        assertEquals(listOf(PRIMARY, otherChannel.url), loaded)
    }

    @Test
    fun `duplicate addresses are tried once`() = runTest {
        val controller = controller()
        controller.play(nova1(StreamAlternative(PRIMARY, StreamType.HLS), backup(1), backup(1)))

        assertEquals(2, controller.state.value.addresses)
    }

    @Test
    fun `alternatives never print their address`() {
        val text = nova1(backup(1)).toString() + backup(2).toString()

        assertFalse("example.com" in text)
    }

    private companion object {
        const val NOVA1 = "id:nova1"
        const val PRIMARY = "https://primary.example.com/nova1.m3u8"
    }
}
