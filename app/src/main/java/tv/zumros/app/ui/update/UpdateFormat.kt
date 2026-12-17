package tv.zumros.app.ui.update

import java.util.Locale

private val TURKISH = Locale.forLanguageTag("tr")
private const val BYTES_PER_MEGABYTE = 1024.0 * 1024

/** A size as the update screen shows it, in megabytes: one decimal, with the Turkish comma. */
internal fun megabytes(bytes: Long): String = String.format(TURKISH, "%.1f", bytes / BYTES_PER_MEGABYTE)
