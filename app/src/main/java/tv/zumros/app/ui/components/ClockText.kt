package tv.zumros.app.ui.components

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Plain java.time, no Android or Compose: the clock's text is tested on the JVM.

data class ClockText(val time: String, val date: String)

private val TURKISH = Locale.forLanguageTag("tr")
private val TIME = DateTimeFormatter.ofPattern("HH:mm", TURKISH)
private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", TURKISH)
internal const val CLOCK_MINUTE_MS = 60_000L

/**
 * Every time the app shows is Turkey's, whatever zone the device is set to (owner, 2026-12-11):
 * a TV stick left on another zone would otherwise show the wrong hour.
 */
val TURKEY_TIME: ZoneId = ZoneId.of("Europe/Istanbul")

/** The time in Turkey as the TV shows it: 24-hour, the date in Turkish ("10 Aralık 2026"). */
fun clockText(epochMs: Long): ClockText {
    val at = Instant.ofEpochMilli(epochMs).atZone(TURKEY_TIME)
    return ClockText(time = TIME.format(at), date = DATE.format(at))
}

/** How long until the minute turns: the clock wakes once a minute, when its text changes. */
fun msUntilNextMinute(epochMs: Long): Long = CLOCK_MINUTE_MS - Math.floorMod(epochMs, CLOCK_MINUTE_MS)
