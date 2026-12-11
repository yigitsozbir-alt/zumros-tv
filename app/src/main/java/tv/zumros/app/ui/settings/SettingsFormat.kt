package tv.zumros.app.ui.settings

import tv.zumros.app.ui.components.TURKEY_TIME
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

// Plain Kotlin and java.time, no Android or Compose: tested on the JVM.

private val TURKISH = Locale.forLanguageTag("tr")
private val UPDATED = DateTimeFormatter.ofPattern("d MMMM yyyy HH:mm", TURKISH)
private const val MB_PER_GB = 1024

/** A video format as people name it, from the MIME type the platform reports. */
fun codecLabel(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
    "video/avc" -> "H.264"
    "video/hevc" -> "H.265"
    "video/x-vnd.on2.vp8" -> "VP8"
    "video/x-vnd.on2.vp9" -> "VP9"
    "video/av01" -> "AV1"
    "video/mpeg2" -> "MPEG-2"
    "video/mp4v-es" -> "MPEG-4"
    "video/3gpp" -> "H.263"
    "video/dolby-vision" -> "Dolby Vision"
    else -> mime.substringAfter('/')
}

/** When the channels were last downloaded, in Turkey's time like the clock: "10 Aralık 2026 23:05". */
fun updatedText(epochMs: Long): String = UPDATED.format(Instant.ofEpochMilli(epochMs).atZone(TURKEY_TIME))

/** A display's refresh rate in hertz, the Turkish way: "60", or "59,94" when it is not a whole number. */
fun refreshRateText(hertz: Float): String {
    val hundredths = Math.round(hertz * 100.0)
    val fraction = hundredths % 100
    return if (fraction == 0L) (hundredths / 100).toString() else "${hundredths / 100},${fraction.toString().padStart(2, '0')}"
}

/** An amount of memory: always in megabytes and, from a gigabyte up, also in gigabytes the Turkish way ("1,9"). */
data class MemorySize(val megabytes: Long, val gigabytes: String?)

fun memorySize(megabytes: Long): MemorySize {
    if (megabytes < MB_PER_GB) return MemorySize(megabytes, null)
    val tenths = Math.round(megabytes * 10.0 / MB_PER_GB)
    val text = if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10},${tenths % 10}"
    return MemorySize(megabytes, text)
}
