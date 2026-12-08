package tv.zumros.app.core.playback

import java.net.URI
import java.net.URISyntaxException

enum class StreamType {
    HLS,
    PROGRESSIVE,

    /** No recognisable extension: tried as progressive first, then as HLS. */
    UNKNOWN,

    /** DASH, Smooth Streaming and similar: no Media3 module for them is included. */
    UNSUPPORTED,
    ;

    companion object {
        private val HLS_EXTENSIONS = setOf("m3u8", "m3u")
        private val PROGRESSIVE_EXTENSIONS = setOf(
            "ts", "mts", "m2ts", "mp4", "m4v", "mkv", "webm", "mov", "mpg", "mpeg", "flv",
            "mp3", "aac", "m4a", "ogg", "opus",
        )
        private val UNSUPPORTED_EXTENSIONS = setOf("mpd", "ism", "isml")

        fun infer(url: String): StreamType {
            val path = try {
                URI(url).path.orEmpty()
            } catch (e: URISyntaxException) {
                return UNKNOWN
            }.lowercase()
            if (path.endsWith("/manifest") && ".ism" in path) return UNSUPPORTED
            val extension = path.substringAfterLast('/').substringAfterLast('.', missingDelimiterValue = "")
            return when (extension) {
                in HLS_EXTENSIONS -> HLS
                in PROGRESSIVE_EXTENSIONS -> PROGRESSIVE
                in UNSUPPORTED_EXTENSIONS -> UNSUPPORTED
                else -> UNKNOWN
            }
        }
    }
}
