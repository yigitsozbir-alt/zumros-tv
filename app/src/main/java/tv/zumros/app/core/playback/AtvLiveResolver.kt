package tv.zumros.app.core.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Resolves ATV's public live player through the broadcaster's own playback endpoints.
 *
 * The returned URL is short-lived and must never be persisted, synced, or logged. Resolve it
 * immediately before playback and resolve it again after an authorization/expiry failure.
 * This client does not proxy media, bypass DRM, or alter geo/access restrictions.
 */
class AtvLiveResolver(
    private val client: OkHttpClient,
    private val metadataUrl: String = METADATA_URL,
    private val tokenUrl: String = TOKEN_URL,
    private val playerUrl: String = PLAYER_URL,
) {
    suspend fun resolve(): String = withContext(Dispatchers.IO) {
        val metadata = getJson(
            client,
            metadataUrl,
            mapOf("Referer" to playerUrl, "Origin" to "https://www.atv.com.tr"),
        )
        if (!metadata.optBoolean("success")) throw IOException("ATV live metadata unavailable")
        if (metadata.optBoolean("IsGeoBlocked")) throw IOException("ATV live stream is unavailable in this region")

        val source = metadata.optString("VideoMobileUrl").ifBlank {
            metadata.optString("VideoUrl")
        }
        if (!source.startsWith("https://") || !source.contains(".m3u8")) {
            throw IOException("ATV live stream address is invalid")
        }

        // The broadcaster's secure-token endpoint signs the current manifest. Never cache it.
        val tokenEndpoint = tokenUrl.toHttpUrl().newBuilder()
            .addQueryParameter("280757", null)
            .addQueryParameter("url", source)
            .build()
        val token = getJson(
            client,
            tokenEndpoint.toString(),
            mapOf("Referer" to playerUrl, "Origin" to "https://www.atv.com.tr"),
        )
        if (!token.optBoolean("Success")) throw IOException("ATV playback authorization unavailable")
        val signed = token.optString("Url")
        val parsed = signed.toHttpUrlOrNullSafe()
            ?: throw IOException("ATV playback authorization returned an invalid address")
        if (parsed.scheme != "https" || !parsed.encodedPath.endsWith(".m3u8")) {
            throw IOException("ATV playback authorization returned an unsupported stream")
        }
        signed
    }

    private fun getJson(client: OkHttpClient, url: String, headers: Map<String, String>): JSONObject {
        val request = Request.Builder().url(url).get().apply {
            headers.forEach { (name, value) -> header(name, value) }
            header("Accept", "application/json")
        }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("ATV playback service returned HTTP ${response.code}")
            val body = response.body?.string()?.takeIf { it.length <= MAX_JSON_CHARS }
                ?: throw IOException("ATV playback service returned an empty response")
            return try {
                JSONObject(body)
            } catch (_: Exception) {
                throw IOException("ATV playback service returned invalid JSON")
            }
        }
    }

    private fun String.toHttpUrlOrNullSafe() = runCatching { toHttpUrl() }.getOrNull()

    private companion object {
        const val PLAYER_URL = "https://www.atv.com.tr/canli-yayin"
        const val METADATA_URL = "https://videojs.tmgrup.com.tr/getvideo/0fe2a405-8afa-4238-b429-e5f96aec3a5c/00000000-0000-0000-0000-000000000000"
        const val TOKEN_URL = "https://securevideotoken.tmgrup.com.tr/webtv/secure"
        const val MAX_JSON_CHARS = 256 * 1024
    }
}
