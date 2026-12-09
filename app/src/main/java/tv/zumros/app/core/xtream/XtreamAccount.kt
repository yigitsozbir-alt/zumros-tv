package tv.zumros.app.core.xtream

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tv.zumros.app.core.playlist.PlaylistError

/** Container format of live streams. HLS is used whenever the account allows it. */
enum class XtreamOutput(val extension: String) {
    TS("ts"),
    HLS("m3u8"),
}

sealed interface XtreamValidation {
    data class Valid(val account: XtreamAccount) : XtreamValidation
    data class Invalid(val error: PlaylistError) : XtreamValidation
}

/**
 * An Xtream Codes sign-in. [server] is normalised (`scheme://host[:port][/path]`, no trailing
 * slash). Held only in memory and in the encrypted credential store: never logged, and
 * never written to the playlist cache, which holds [XtreamPlaylist] placeholders instead.
 *
 * [alternateOutput] is a second format the account declared, if any. The same stream id in
 * that format is the same channel, so it is a safe address to recover to.
 */
data class XtreamAccount(
    val server: String,
    val username: String,
    val password: String,
    val output: XtreamOutput = XtreamOutput.TS,
    val alternateOutput: XtreamOutput? = null,
) {
    fun apiUrl(action: String? = null): HttpUrl = server.toHttpUrl().newBuilder()
        .addPathSegment("player_api.php")
        .addQueryParameter("username", username)
        .addQueryParameter("password", password)
        .apply { if (action != null) addQueryParameter("action", action) }
        .build()

    /** The playable address of a cached [XtreamPlaylist] placeholder, or null for anything else. */
    fun streamUrl(placeholder: String): String? = streamUrl(placeholder, output)

    /** The same stream in [alternateOutput], or null when the account declared no other format. */
    fun alternateStreamUrl(placeholder: String): String? =
        alternateOutput?.takeIf { it != output }?.let { streamUrl(placeholder, it) }

    private fun streamUrl(placeholder: String, format: XtreamOutput): String? {
        val id = XtreamPlaylist.streamId(placeholder) ?: return null
        return server.toHttpUrl().newBuilder()
            .addPathSegment("live")
            .addPathSegment(username)
            .addPathSegment(password)
            .addPathSegment("$id.${format.extension}")
            .build()
            .toString()
    }

    /** Identifies the source for saved customisations; deliberately leaves out the password. */
    val sourceId: String get() = "xtream:$server|$username"

    override fun toString(): String = "XtreamAccount(server=<redacted>, username=<redacted>, password=<redacted>, output=$output, alternateOutput=$alternateOutput)"

    companion object {
        private const val MAX_FIELD_LENGTH = 256
        private val API_FILES = setOf("player_api.php", "get.php", "xmltv.php", "panel_api.php")

        fun validate(server: String, username: String, password: String): XtreamValidation {
            val normalized = normalizeServer(server) ?: return XtreamValidation.Invalid(PlaylistError.InvalidServer)
            val user = username.trim()
            val pass = password.trim()
            return when {
                user.isEmpty() -> XtreamValidation.Invalid(PlaylistError.MissingUsername)
                pass.isEmpty() -> XtreamValidation.Invalid(PlaylistError.MissingPassword)
                !isUsable(user) || !isUsable(pass) -> XtreamValidation.Invalid(PlaylistError.InvalidCredentialCharacters)
                else -> XtreamValidation.Valid(XtreamAccount(normalized, user, pass))
            }
        }

        /** Adds `http://` when no scheme is typed, and drops a pasted API file, query or credentials. */
        private fun normalizeServer(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.host.isEmpty()) return null
            val segments = url.pathSegments.filter { it.isNotEmpty() }.toMutableList()
            if (segments.lastOrNull()?.lowercase() in API_FILES) segments.removeAt(segments.lastIndex)
            val builder = url.newBuilder().query(null).fragment(null).username("").password("").encodedPath("/")
            segments.forEach { builder.addPathSegment(it) }
            return builder.build().toString().trimEnd('/')
        }

        private fun isUsable(field: String) =
            field.length <= MAX_FIELD_LENGTH && field.none { it.isWhitespace() || it.isISOControl() }
    }
}

/** Credential-free stand-ins for stream addresses in the cached Xtream playlist: `xtream:///live/<id>`. */
object XtreamPlaylist {
    const val SCHEME = "xtream"
    val SCHEMES: Set<String> = setOf(SCHEME)
    private const val PREFIX = "xtream:///live/"
    private val STREAM_ID = Regex("[A-Za-z0-9_-]{1,32}")

    fun placeholder(streamId: String): String = PREFIX + streamId

    fun streamId(url: String): String? =
        if (url.startsWith(PREFIX)) url.substring(PREFIX.length).takeIf(STREAM_ID::matches) else null

    fun isValidStreamId(id: String): Boolean = STREAM_ID.matches(id)
}
