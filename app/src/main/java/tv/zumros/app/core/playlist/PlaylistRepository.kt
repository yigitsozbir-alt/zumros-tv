package tv.zumros.app.core.playlist

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed interface PlaylistError {
    data object InvalidUrl : PlaylistError
    data object Network : PlaylistError
    data class Http(val code: Int) : PlaylistError
    data object TooLarge : PlaylistError
    data object NoChannels : PlaylistError
    data object Storage : PlaylistError
}

sealed interface PlaylistLoad {
    data class Loaded(val playlist: Playlist) : PlaylistLoad
    data class Failed(val error: PlaylistError) : PlaylistLoad
}

class PlaylistRepository(
    private val client: OkHttpClient,
    private val storageDir: File,
    private val io: CoroutineDispatcher,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val cacheFile get() = File(storageDir, "playlist.m3u")
    private val tempFile get() = File(storageDir, "playlist.m3u.download")

    suspend fun import(url: String): PlaylistLoad = withContext(io) {
        val validUrl = StreamUrls.resolve(url.trim(), baseUrl = null, StreamUrls.NETWORK_SCHEMES)
            ?: return@withContext PlaylistLoad.Failed(PlaylistError.InvalidUrl)
        if (!storageDir.isDirectory && !storageDir.mkdirs()) {
            return@withContext PlaylistLoad.Failed(PlaylistError.Storage)
        }
        val download = download(validUrl)
        if (download != null) {
            tempFile.delete()
            return@withContext PlaylistLoad.Failed(download)
        }
        val result = parseFile(tempFile, validUrl)
        if (result is PlaylistLoad.Loaded) {
            try {
                Files.move(
                    tempFile.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: IOException) {
                tempFile.delete()
                return@withContext PlaylistLoad.Failed(PlaylistError.Storage)
            }
        } else {
            tempFile.delete()
        }
        result
    }

    /** Null when nothing has been imported yet. */
    suspend fun loadCached(sourceUrl: String): PlaylistLoad? = withContext(io) {
        if (!cacheFile.isFile) null else parseFile(cacheFile, sourceUrl)
    }

    suspend fun loadBuiltIn(open: () -> InputStream, allowedSchemes: Set<String>): PlaylistLoad =
        withContext(io) {
            try {
                open().bufferedReader().use { reader ->
                    toLoad(M3uParser(allowedSchemes).parse(reader), sourceUrl = null)
                }
            } catch (e: IOException) {
                PlaylistLoad.Failed(PlaylistError.Storage)
            }
        }

    private fun download(url: String): PlaylistError? {
        val request = Request.Builder().url(url).build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return PlaylistError.Http(response.code)
                val body = response.body
                if (body.contentLength() > maxBytes) return PlaylistError.TooLarge
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        if (!copyWithLimit(input, output)) return PlaylistError.TooLarge
                    }
                }
                null
            }
        } catch (e: IOException) {
            PlaylistError.Network
        } catch (e: IllegalArgumentException) {
            PlaylistError.InvalidUrl
        }
    }

    private fun copyWithLimit(input: InputStream, output: java.io.OutputStream): Boolean {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return true
            total += read
            if (total > maxBytes) return false
            output.write(buffer, 0, read)
        }
    }

    private fun parseFile(file: File, sourceUrl: String): PlaylistLoad =
        try {
            file.bufferedReader().use { reader -> toLoad(M3uParser().parse(reader, baseUrl = sourceUrl), sourceUrl) }
        } catch (e: IOException) {
            PlaylistLoad.Failed(PlaylistError.Storage)
        }

    private fun toLoad(result: M3uParseResult, sourceUrl: String?): PlaylistLoad = when (result) {
        is M3uParseResult.ChannelList ->
            if (result.playlist.channels.isEmpty()) {
                PlaylistLoad.Failed(PlaylistError.NoChannels)
            } else {
                PlaylistLoad.Loaded(result.playlist)
            }

        M3uParseResult.HlsStream ->
            if (sourceUrl == null) {
                PlaylistLoad.Failed(PlaylistError.NoChannels)
            } else {
                PlaylistLoad.Loaded(singleStreamPlaylist(sourceUrl))
            }
    }

    private fun singleStreamPlaylist(url: String) = Playlist(
        channels = listOf(
            Channel(
                key = "url:$url",
                number = 1,
                name = "",
                group = null,
                logoUrl = null,
                streamUrl = url,
                tvgId = null,
                tvgName = null,
                userAgent = null,
                referrer = null,
                drmProtected = false,
            ),
        ),
        epgUrls = emptyList(),
        skippedEntries = 0,
        truncated = false,
    )

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 20L * 1024 * 1024
        private const val BUFFER_SIZE = 16 * 1024
    }
}
