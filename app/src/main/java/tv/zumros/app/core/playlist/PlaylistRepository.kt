package tv.zumros.app.core.playlist

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamClient
import tv.zumros.app.core.xtream.XtreamOutput
import tv.zumros.app.core.xtream.XtreamPlaylist
import tv.zumros.app.core.xtream.XtreamResult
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

    // Xtream Codes sign-in: form checks first, then the server's answers.
    data object InvalidServer : PlaylistError
    data object MissingUsername : PlaylistError
    data object MissingPassword : PlaylistError
    data object InvalidCredentialCharacters : PlaylistError
    data object InvalidCredentials : PlaylistError
    data object AccountExpired : PlaylistError
    data object AccountDisabled : PlaylistError
    data object NotXtream : PlaylistError

    /** The saved sign-in can't be decrypted any more, for example after the device's keys were reset. */
    data object CredentialsUnavailable : PlaylistError
}

sealed interface PlaylistLoad {
    /**
     * [xtreamOutput] is set by an Xtream import: the stream format the account allows;
     * [xtreamAlternate] is the other format it declared, if any.
     */
    data class Loaded(
        val playlist: Playlist,
        val xtreamOutput: XtreamOutput? = null,
        val xtreamAlternate: XtreamOutput? = null,
    ) : PlaylistLoad
    data class Failed(val error: PlaylistError) : PlaylistLoad
}

class PlaylistRepository(
    private val client: OkHttpClient,
    private val storageDir: File,
    private val io: CoroutineDispatcher,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val xtream = XtreamClient(client, clock)

    // One cache per source, so an import that is abandoned half-way can't leave the saved
    // source pointing at another source's channels.
    private fun cacheFileFor(sourceId: String) = File(storageDir, "$CACHE_PREFIX${SourceNames.hash(sourceId)}$CACHE_SUFFIX")

    /** The single cache of versions that kept one; read until the next import replaces it. */
    private val legacyCacheFile get() = File(storageDir, "playlist.m3u")

    /** [cacheId] names the cache: by default the address, for a catalog source its id, so a new address keeps it. */
    suspend fun import(url: String, cacheId: String = sourceIdOf(url)): PlaylistLoad = withContext(io) {
        val validUrl = StreamUrls.resolve(url.trim(), baseUrl = null, StreamUrls.NETWORK_SCHEMES)
            ?: return@withContext PlaylistLoad.Failed(PlaylistError.InvalidUrl)
        val temp = newTempFile() ?: return@withContext PlaylistLoad.Failed(PlaylistError.Storage)
        val download = download(validUrl, temp)
        if (download != null) {
            temp.delete()
            return@withContext PlaylistLoad.Failed(download)
        }
        val result = parseFile(temp, validUrl, StreamUrls.NETWORK_SCHEMES)
        if (result is PlaylistLoad.Loaded) {
            if (!commit(temp, cacheFileFor(cacheId))) return@withContext PlaylistLoad.Failed(PlaylistError.Storage)
        } else {
            temp.delete()
        }
        result
    }

    private fun newTempFile(): File? = try {
        if (!storageDir.isDirectory) storageDir.mkdirs()
        File.createTempFile(CACHE_PREFIX, TEMP_SUFFIX, storageDir)
    } catch (e: IOException) {
        null
    }

    private fun commit(temp: File, cache: File): Boolean = try {
        Files.move(temp.toPath(), cache.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        true
    } catch (e: IOException) {
        temp.delete()
        false
    }

    /** Signs in, then caches the account's live channels with placeholder stream addresses. */
    suspend fun importXtream(account: XtreamAccount, cacheId: String = account.sourceId): PlaylistLoad = withContext(io) {
        val temp = newTempFile() ?: return@withContext PlaylistLoad.Failed(PlaylistError.Storage)
        val written = try {
            temp.bufferedWriter().use { xtream.writeChannels(account, it, maxBytes) }
        } catch (e: IOException) {
            XtreamResult.Failed(PlaylistError.Storage)
        }
        if (written is XtreamResult.Failed) {
            temp.delete()
            return@withContext PlaylistLoad.Failed(written.error)
        }
        when (val result = parseFile(temp, baseUrl = null, XtreamPlaylist.SCHEMES)) {
            is PlaylistLoad.Loaded -> if (commit(temp, cacheFileFor(cacheId))) {
                (written as XtreamResult.Written).let { result.copy(xtreamOutput = it.output, xtreamAlternate = it.alternateOutput) }
            } else {
                PlaylistLoad.Failed(PlaylistError.Storage)
            }

            is PlaylistLoad.Failed -> {
                temp.delete()
                result
            }
        }
    }

    /** Null when nothing has been imported from [sourceUrl] yet. */
    suspend fun loadCached(sourceUrl: String, cacheId: String = sourceIdOf(sourceUrl)): PlaylistLoad? = withContext(io) {
        val file = cacheFileFor(cacheId).takeIf { it.isFile }
            ?: legacyCacheFile.takeIf { it.isFile && cacheId == sourceIdOf(sourceUrl) }
            ?: return@withContext null
        parseFile(file, sourceUrl, StreamUrls.NETWORK_SCHEMES)
    }

    /** The cached channels of [account]; null when nothing has been imported for it yet. */
    suspend fun loadCachedXtream(account: XtreamAccount, cacheId: String = account.sourceId): PlaylistLoad? = withContext(io) {
        val file = cacheFileFor(cacheId)
        if (!file.isFile) null else parseFile(file, baseUrl = null, XtreamPlaylist.SCHEMES)
    }

    /** Deletes the cached playlists of every source but [sourceId]. */
    suspend fun retainOnly(sourceId: String) {
        withContext(io) {
            val keep = cacheFileFor(sourceId).name
            storageDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name != keep && file.name.endsWith(CACHE_SUFFIX)) file.delete()
            }
        }
    }

    /** Deletes every cached playlist, for a sign-out. */
    suspend fun deleteAll() {
        withContext(io) {
            storageDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(CACHE_SUFFIX) || file == legacyCacheFile)) file.delete()
            }
        }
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

    private fun download(url: String, target: File): PlaylistError? {
        val request = Request.Builder().url(url).build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return PlaylistError.Http(response.code)
                val body = response.body
                if (body.contentLength() > maxBytes) return PlaylistError.TooLarge
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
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

    private fun parseFile(file: File, baseUrl: String?, schemes: Set<String>): PlaylistLoad =
        try {
            file.bufferedReader().use { reader -> toLoad(M3uParser(schemes).parse(reader, baseUrl = baseUrl), baseUrl) }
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
        private const val CACHE_PREFIX = "playlist-"
        private const val CACHE_SUFFIX = ".m3u"
        private const val TEMP_SUFFIX = ".download"

        /** The id a playlist URL's cache and saved lineup are kept under. */
        fun sourceIdOf(url: String): String = "m3u:${url.trim()}"
    }
}
