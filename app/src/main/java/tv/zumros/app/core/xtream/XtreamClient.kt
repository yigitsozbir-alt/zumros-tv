package tv.zumros.app.core.xtream

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.JsonReader
import tv.zumros.app.core.playlist.M3uParser
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.playlist.StreamUrls
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Writer

sealed interface XtreamResult {
    /** [alternateOutput] is the other format the account declared, if any. */
    data class Written(val channels: Int, val output: XtreamOutput, val alternateOutput: XtreamOutput? = null) : XtreamResult
    data class Failed(val error: PlaylistError) : XtreamResult
}

/**
 * Reads an account's live channels through the Xtream Codes `player_api.php` and writes
 * them as an M3U playlist whose stream addresses are [XtreamPlaylist] placeholders, so the
 * existing parser and cache serve both source types and no credential reaches the disk.
 * Blocking: call it on an I/O dispatcher.
 */
class XtreamClient(private val client: OkHttpClient, private val clock: () -> Long) {

    fun writeChannels(account: XtreamAccount, out: Writer, maxBytes: Long): XtreamResult {
        val accepted = when (val signIn = fetch(account.apiUrl(), SIGN_IN_MAX_BYTES, ::readSignIn)) {
            is Fetch.Failed -> return XtreamResult.Failed(signIn.error)
            is Fetch.Ok -> when (val result = signIn.value) {
                is SignIn.Refused -> return XtreamResult.Failed(result.error)
                is SignIn.Accepted -> result
            }
        }
        val categories = (fetch(account.apiUrl("get_live_categories"), CATEGORIES_MAX_BYTES, ::readCategories) as? Fetch.Ok)
            ?.value.orEmpty()
        val writer = GuardedWriter(out)
        return when (val streams = fetch(account.apiUrl("get_live_streams"), maxBytes) { writeStreams(it, categories, writer) }) {
            is Fetch.Failed -> XtreamResult.Failed(streams.error)
            is Fetch.Ok -> when (val count = streams.value) {
                null -> XtreamResult.Failed(PlaylistError.NotXtream)
                0 -> XtreamResult.Failed(PlaylistError.NoChannels)
                else -> XtreamResult.Written(count, accepted.output, accepted.alternate)
            }
        }
    }

    private fun readSignIn(json: JsonReader): SignIn {
        val root = json.readValue() as? Map<*, *> ?: throw JsonFormatException("not an object")
        if ("user_info" !in root) throw JsonFormatException("no user_info")
        val user = root["user_info"] as? Map<*, *> ?: return SignIn.Refused(PlaylistError.InvalidCredentials)
        val auth = user["auth"] as? String
        if (auth != "1" && auth != "true") return SignIn.Refused(PlaylistError.InvalidCredentials)
        val status = (user["status"] as? String)?.trim()
        when {
            status == null || status.equals("Active", ignoreCase = true) -> Unit
            status.equals("Expired", ignoreCase = true) -> return SignIn.Refused(PlaylistError.AccountExpired)
            else -> return SignIn.Refused(PlaylistError.AccountDisabled)
        }
        val expiresAtSeconds = (user["exp_date"] as? String)?.toLongOrNull()
        if (expiresAtSeconds != null && expiresAtSeconds > 0 && expiresAtSeconds * MILLIS_PER_SECOND < clock()) {
            return SignIn.Refused(PlaylistError.AccountExpired)
        }
        val formats = (user["allowed_output_formats"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.lowercase() }
        val declared = XtreamOutput.entries.filter { it.extension in formats }
        val output = if (XtreamOutput.HLS in declared) XtreamOutput.HLS else XtreamOutput.TS
        return SignIn.Accepted(output, alternate = declared.firstOrNull { it != output })
    }

    private fun readCategories(json: JsonReader): Map<String, String> {
        val names = HashMap<String, String>()
        json.forEachInArray { element ->
            val category = element as? Map<*, *> ?: return@forEachInArray
            val id = category["category_id"] as? String ?: return@forEachInArray
            val name = clean(category["category_name"] as? String).takeIf { it.isNotEmpty() } ?: return@forEachInArray
            names[id] = name
        }
        return names
    }

    /** The number of channels written, or null when the answer is not a channel list. */
    private fun writeStreams(json: JsonReader, categories: Map<String, String>, out: GuardedWriter): Int? {
        out.write("#EXTM3U\n")
        var written = 0
        val isList = json.forEachInArray { element ->
            val stream = element as? Map<*, *> ?: return@forEachInArray
            val id = (stream["stream_id"] as? String)?.takeIf(XtreamPlaylist::isValidStreamId) ?: return@forEachInArray
            val number = (stream["num"] as? String)?.toIntOrNull()?.takeIf { it in 1..M3uParser.MAX_CHANNEL_NUMBER }
            val logo = (stream["stream_icon"] as? String)?.trim()
                ?.let { StreamUrls.resolve(it, baseUrl = null, StreamUrls.NETWORK_SCHEMES) }
            val group = (stream["category_id"] as? String)?.let(categories::get)
            out.write(
                buildString {
                    append("#EXTINF:-1")
                    if (number != null) append(" tvg-chno=\"").append(number).append('"')
                    if (logo != null) append(" tvg-logo=\"").append(clean(logo)).append('"')
                    if (group != null) append(" group-title=\"").append(group).append('"')
                    append(',').append(clean(stream["name"] as? String)).append('\n')
                    append(XtreamPlaylist.placeholder(id)).append('\n')
                },
            )
            written++
        }
        return if (isList) written else null
    }

    private fun <T> fetch(url: HttpUrl, maxBytes: Long, read: (JsonReader) -> T): Fetch<T> = try {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            when {
                response.code == HTTP_UNAUTHORIZED -> Fetch.Failed(PlaylistError.InvalidCredentials)
                !response.isSuccessful -> Fetch.Failed(PlaylistError.Http(response.code))
                response.body.contentLength() > maxBytes -> Fetch.Failed(PlaylistError.TooLarge)
                else -> {
                    val body = LimitedInputStream(response.body.byteStream(), maxBytes)
                    Fetch.Ok(read(JsonReader(InputStreamReader(body, Charsets.UTF_8))))
                }
            }
        }
    } catch (e: SizeLimitExceeded) {
        Fetch.Failed(PlaylistError.TooLarge)
    } catch (e: StorageFailure) {
        Fetch.Failed(PlaylistError.Storage)
    } catch (e: JsonFormatException) {
        Fetch.Failed(PlaylistError.NotXtream)
    } catch (e: IOException) {
        Fetch.Failed(PlaylistError.Network)
    }

    private sealed interface Fetch<out T> {
        data class Ok<T>(val value: T) : Fetch<T>
        data class Failed(val error: PlaylistError) : Fetch<Nothing>
    }

    private sealed interface SignIn {
        data class Accepted(val output: XtreamOutput, val alternate: XtreamOutput?) : SignIn
        data class Refused(val error: PlaylistError) : SignIn
    }

    private class SizeLimitExceeded : IOException()

    /** A failure writing the cache, kept apart from network failures. */
    private class StorageFailure(cause: IOException) : RuntimeException(cause)

    private class GuardedWriter(private val out: Writer) {
        fun write(text: String) = try {
            out.write(text)
        } catch (e: IOException) {
            throw StorageFailure(e)
        }
    }

    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var total = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }

        private fun count(bytes: Int) {
            total += bytes
            if (total > limit) throw SizeLimitExceeded()
        }
    }

    private companion object {
        const val SIGN_IN_MAX_BYTES = 256L * 1024
        const val CATEGORIES_MAX_BYTES = 2L * 1024 * 1024
        const val HTTP_UNAUTHORIZED = 401
        const val MILLIS_PER_SECOND = 1_000L
        val LINE_BREAKS = Regex("[\\r\\n\\t]+")

        /** One line, no double quotes: values go inside quoted M3U attributes or after the title comma. */
        fun clean(text: String?): String = text.orEmpty().replace('"', '\'').replace(LINE_BREAKS, " ").trim()
    }
}
