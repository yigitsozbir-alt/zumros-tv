package tv.zumros.app.core.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.File
import java.io.IOException

/** How much of a file has arrived; [total] is null when the server does not say how long it is. */
internal data class DownloadProgress(val received: Long, val total: Long?)

/** What came back for a text the updater asked for. */
internal sealed interface FetchedText {
    data class Body(val text: String) : FetchedText

    /** The server answered that the file is not there: no release, or an asset that is gone. */
    data object Absent : FetchedText

    /** Nothing usable came back this time: no network, a refused or busy server, an answer too long. */
    data object Failed : FetchedText
}

/** Fetches an update's files, never more than the caller allows and never leaving half a file. */
internal class UpdateDownloader(
    private val client: OkHttpClient,
    private val io: CoroutineDispatcher,
) {

    /** The body as text, unless it could not be fetched or is longer than [maxBytes]. */
    suspend fun text(url: String, maxBytes: Long): FetchedText = withContext(io) {
        fetch(url, ACCEPT_JSON, failed = FetchedText.Failed) { response ->
            when {
                response.code in ABSENT -> FetchedText.Absent
                !response.isSuccessful || response.body.contentLength() > maxBytes -> FetchedText.Failed
                else -> {
                    val source = response.body.source()
                    val buffer = Buffer()
                    while (buffer.size <= maxBytes) {
                        if (source.read(buffer, maxBytes + 1 - buffer.size) < 0) break
                    }
                    if (buffer.size > maxBytes) FetchedText.Failed else FetchedText.Body(buffer.readUtf8())
                }
            }
        }
    }

    /**
     * Saves the body as [into] and says whether it did. A body longer than [maxBytes], a refused
     * request, a broken connection or a cancelled caller leaves [into] as it was. [onProgress]
     * hears how much has arrived, every [PROGRESS_STEP_BYTES] and once at the end, on the
     * caller's [io] thread.
     */
    suspend fun file(
        url: String,
        into: File,
        maxBytes: Long,
        onProgress: (DownloadProgress) -> Unit = {},
    ): Boolean = withContext(io) {
        val caller = coroutineContext
        val part = File(into.parentFile, into.name + PART_SUFFIX)
        try {
            fetch(url, ACCEPT_PACKAGE, failed = false) { response ->
                val length = response.body.contentLength()
                if (!response.isSuccessful || length > maxBytes) return@fetch false
                val total = length.takeIf { it >= 0 }
                into.parentFile?.mkdirs()
                val source = response.body.source()
                var received = 0L
                var reported = 0L
                onProgress(DownloadProgress(0, total))
                part.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        // A blocking read never notices on its own that nobody waits for it any more.
                        caller.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        received += count
                        if (received > maxBytes) return@fetch false
                        output.write(buffer, 0, count)
                        if (received - reported >= PROGRESS_STEP_BYTES) {
                            reported = received
                            onProgress(DownloadProgress(received, total))
                        }
                    }
                }
                if (reported != received) onProgress(DownloadProgress(received, total))
                if (into.exists() && !into.delete()) return@fetch false
                part.renameTo(into)
            }
        } finally {
            part.delete()
        }
    }

    /** What [read] makes of the answer, or [failed] when no answer came. */
    private fun <T> fetch(url: String, accept: String, failed: T, read: (Response) -> T): T {
        val address = url.toHttpUrlOrNull() ?: return failed
        val request = Request.Builder().url(address)
            .header("Accept", accept)
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(request).execute().use(read)
        } catch (_: IOException) {
            failed
        }
    }

    companion object {
        /** Often enough for a smooth bar, rarely enough that a fast download never floods its listener. */
        const val PROGRESS_STEP_BYTES = 64 * 1024

        private const val ACCEPT_JSON = "application/vnd.github+json"
        private const val ACCEPT_PACKAGE = "application/octet-stream"
        private const val USER_AGENT = "ZUMROS-TV-Updater"
        private const val PART_SUFFIX = ".part"

        /** Answers that say the file is gone, not that it could not be given now. */
        private val ABSENT = setOf(404, 410)
    }
}
