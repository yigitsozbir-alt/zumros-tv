package tv.zumros.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ClockTest {

    private val istanbul = ZoneId.of("Europe/Istanbul")

    private fun at(hour: Int, minute: Int, second: Int = 0, millis: Int = 0): Long =
        ZonedDateTime.of(2026, 12, 10, hour, minute, second, millis * 1_000_000, istanbul).toInstant().toEpochMilli()

    @Test
    fun `the clock shows the 24-hour time and the date with the short day, in Turkish`() {
        assertEquals(ClockText(time = "21:24", date = "10 Aralık 2026, Per"), clockText(at(21, 24, 5), istanbul))
    }

    @Test
    fun `early hours keep their leading zero`() {
        assertEquals("09:05", clockText(at(9, 5), istanbul).time)
        assertEquals("00:00", clockText(at(0, 0), istanbul).time)
    }

    @Test
    fun `the clock follows the device's time zone`() {
        assertEquals("18:24", clockText(at(21, 24), ZoneId.of("UTC")).time)
    }

    @Test
    fun `the next update comes when the minute turns, not on a fixed beat`() {
        assertEquals(54_750L, msUntilNextMinute(at(21, 24, 5, 250)))
        assertEquals(60_000L, msUntilNextMinute(at(21, 24)))
        assertEquals(1L, msUntilNextMinute(at(21, 24, 59, 999)))
    }
}
