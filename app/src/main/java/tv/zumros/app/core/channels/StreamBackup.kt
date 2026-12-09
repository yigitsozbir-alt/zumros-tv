package tv.zumros.app.core.channels

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Another address for a channel, linked by the user. Recovery tries backups only for the
 * channel they are linked to. Playlists don't say which entries are the same channel, so a
 * backup is never linked automatically: entries that look alike are only suggested.
 */
sealed interface StreamBackup {

    /** Another entry of the same playlist, by channel key; its address is read from the playlist at playback. */
    data class Entry(val key: String) : StreamBackup

    /** An address the user typed for this channel. */
    data class Address(val url: String) : StreamBackup {
        // A typed address can carry a token, so it never reaches logs or crash reports.
        override fun toString(): String = "Address(<redacted>)"
    }

    companion object {
        const val MAX_PER_CHANNEL = 4
        const val MAX_ADDRESS_LENGTH = 2_048

        private val SCHEMES = setOf("http", "https")

        /** Words that tell versions of one channel apart, not channels from each other. */
        private val VARIANT_WORDS = setOf(
            "hd", "fhd", "uhd", "sd", "hq", "4k", "8k", "1080p", "720p", "hevc", "h264", "h265", "backup", "yedek",
        )

        /** A complete http or https address, or null. */
        fun address(text: String): Address? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_ADDRESS_LENGTH || trimmed.any { it.isWhitespace() }) return null
            val uri = try {
                URI(trimmed)
            } catch (e: URISyntaxException) {
                return null
            }
            if (uri.scheme?.lowercase(Locale.ROOT) !in SCHEMES || uri.host.isNullOrEmpty()) return null
            return Address(trimmed)
        }

        /** A channel name without case, punctuation or quality words: "Nova 1 HD" and "nova-1" fold alike. */
        internal fun foldName(name: String): String {
            val words = name.lowercase(Locale.ROOT).split(NON_WORD)
            val builder = StringBuilder(name.length)
            for (word in words) if (word.isNotEmpty() && word !in VARIANT_WORDS) builder.append(word)
            return builder.toString()
        }

        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    }
}
