package tv.zumros.app.core.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.File
import java.io.IOException

/** Fetches an update's files, never more than the caller allows and never leaving half a file. */
internal class UpdateDownloader(
    private val client: OkHttpClient,
    private val io: CoroutineDispatcher,
) {

    /** The body as text, or null when it could not be fetched or is longer than [maxBytes]. */
    suspend fun text(url: String, maxBytes: Long): String? = withContext(io) {
        fetch(url, ACCEPT_JSON) { response ->
            if (response.body.contentLength() > maxBytes) return@fetch null
            val source = response.body.source()
            val buffer = Buffer()
            while (buffer.size <= maxBytes) {
                if (source.read(buffer, maxBytes + 1 - buffer.size) < 0) break
            }
            if (buffer.size > maxBytes) null else buffer.readUtf8()
        }
    }

    /**
     * Saves the body as [into] and says whether it did. A body longer than [maxBytes], a refused
     * request or a broken connection leaves [into] as it was.
     */
    suspend fun file(url: String, into: File, maxBytes: Long): Boolean = withContext(io) {
        val part = File(into.parentFile, into.name + PART_SUFFIX)
        try {
            fetch(url, ACCEPT_PACKAGE) { response ->
                if (response.body.contentLength() > maxBytes) return@fetch null
                into.parentFile?.mkdirs()
                val source = response.body.source()
                var total = 0L
                part.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) return@fetch null
                        output.write(buffer, 0, count)
                    }
                }
                if (into.exists() && !into.delete()) return@fetch null
                if (part.renameTo(into)) true else null
            } ?: false
        } finally {
            part.delete()
        }
    }

    private fun <T> fetch(url: String, accept: String, read: (Response) -> T?): T? {
        val address = url.toHttpUrlOrNull() ?: return null
        val request = Request.Builder().url(address)
            .header("Accept", accept)
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else read(response)
            }
        } catch (_: IOException) {
            null
        }
    }

    private companion object {
        const val ACCEPT_JSON = "application/vnd.github+json"
        const val ACCEPT_PACKAGE = "application/octet-stream"
        const val USER_AGENT = "ZUMROS-TV-Updater"
        const val PART_SUFFIX = ".part"
    }
}
