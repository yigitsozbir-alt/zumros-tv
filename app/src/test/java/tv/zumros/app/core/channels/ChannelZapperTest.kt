package tv.zumros.app.core.channels

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelZapperTest {

    @Test
    fun `steps wrap around in both directions`() {
        assertEquals(1, stepChannelIndex(current = 0, delta = 1, size = 3))
        assertEquals(0, stepChannelIndex(current = 2, delta = 1, size = 3))
        assertEquals(2, stepChannelIndex(current = 0, delta = -1, size = 3))
        assertEquals(0, stepChannelIndex(current = 0, delta = 1, size = 1))
    }

    @Test
    fun `steps from no channel start at the matching end`() {
        assertEquals(0, stepChannelIndex(current = -1, delta = 1, size = 5))
        assertEquals(4, stepChannelIndex(current = -1, delta = -1, size = 5))
        assertEquals(-1, stepChannelIndex(current = 0, delta = 1, size = 0))
    }

    @Test
    fun `rapid presses load only the channel the user stops on`() = runTest {
        val settled = mutableListOf<Int>()
        val zapper = ChannelZapper(backgroundScope, settleDelayMs = 350) { settled += it }

        zapper.request(1)
        advanceTimeBy(200)
        zapper.request(2)
        advanceTimeBy(200)
        zapper.request(3)
        assertEquals(3, zapper.pendingIndex)
        advanceTimeBy(349)
        runCurrent()
        assertEquals(emptyList<Int>(), settled)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(3), settled)
        assertNull(zapper.pendingIndex)
    }

    @Test
    fun `commit now skips the settle delay and cancels a pending request`() = runTest {
        val settled = mutableListOf<Int>()
        val zapper = ChannelZapper(backgroundScope, settleDelayMs = 350) { settled += it }

        zapper.request(4)
        zapper.commitNow(9)
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf(9), settled)
    }

    @Test
    fun `cancel drops a pending request`() = runTest {
        val settled = mutableListOf<Int>()
        val zapper = ChannelZapper(backgroundScope, settleDelayMs = 350) { settled += it }

        zapper.request(4)
        zapper.cancel()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(emptyList<Int>(), settled)
    }
}
