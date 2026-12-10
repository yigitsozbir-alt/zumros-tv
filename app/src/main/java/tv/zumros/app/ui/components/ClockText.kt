package tv.zumros.app.ui.components

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Plain java.time, no Android or Compose: the clock's text is tested on the JVM.

data class ClockText(val time: String, val date: String)

private val TURKISH = Locale.forLanguageTag("tr")
private val TIME = DateTimeFormatter.ofPattern("HH:mm", TURKISH)
private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy, EEE", TURKISH)
internal const val CLOCK_MINUTE_MS = 60_000L

/** The device's time as the TV shows it: 24-hour, the date in Turkish with the short day ("10 Aralık 2026, Per"). */
fun clockText(epochMs: Long, zone: ZoneId): ClockText {
    val at = Instant.ofEpochMilli(epochMs).atZone(zone)
    return ClockText(time = TIME.format(at), date = DATE.format(at))
}

/** How long until the minute turns: the clock wakes once a minute, when its text changes. */
fun msUntilNextMinute(epochMs: Long): Long = CLOCK_MINUTE_MS - Math.floorMod(epochMs, CLOCK_MINUTE_MS)
