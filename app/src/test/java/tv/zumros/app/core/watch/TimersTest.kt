package tv.zumros.app.core.watch

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimersTest {

    private val ran = mutableListOf<String>()

    @Test
    fun aTimerSetAgainRunsOnceAndLater() = runTest {
        val timers = Timers(backgroundScope)
        timers.after("ping", 1_000) { ran += "first" }
        advanceTimeBy(900)
        timers.after("ping", 1_000) { ran += "second" }
        timers.after("pong", 1_000) { ran += "other" }
        advanceTimeBy(999)
        assertEquals(emptyList<String>(), ran)
        advanceTimeBy(2)
        assertEquals(listOf("second", "other"), ran)
    }

    @Test
    fun aTimerIsWaitedForUntilItRunsOrIsGivenUp() = runTest {
        val timers = Timers(backgroundScope)
        timers.after("one", 1_000) { ran += "one waits: ${"one" in timers}" }
        timers.after("two", 1_000) { ran += "two" }
        timers.after("three", 2_000) { ran += "three" }
        assertTrue("one" in timers)
        timers.cancel("two")
        assertFalse("two" in timers)
        advanceTimeBy(1_001)
        assertEquals(listOf("one waits: false"), ran)
        timers.cancelAll()
        assertFalse("three" in timers)
        advanceTimeBy(5_000)
        assertEquals(1, ran.size)
    }
}
