package tv.zumros.app.core.playback

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.JsonReader
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.playback.SigningFailure.Kind
import tv.zumros.app.core.playback.SigningFailure.Stage
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.InterruptedIOException
import kotlin.coroutines.resume

/**
 * Asks a broadcaster's own services for a channel's stream, the way its web player does:
 * 1. The metadata service, at the channel's address, names the unsigned HLS address
 *    (`VideoUrl`, else `VideoMobileUrl`), unless the region is blocked (`IsGeoBlocked`).
 * 2. The token service, at [StreamAlternative.tokenUrl] with `url=<that address>` added,
 *    answers `Url`: the same address signed for a limited time.
 *
 * Both are asked with the playlist entry's referrer, its origin and the stream's user agent,
 * as the player page would be. Nothing is forged or bypassed: an address the services refuse
 * is not played. A signed address is reused, in memory only, until shortly before the expiry
 * it carries (`e`, Unix seconds), or briefly when it carries none. A cancelled caller cancels
 * the request in flight.
 */
class WebPlayerSigner(
    client: OkHttpClient,
    /** The user agent the streams are fetched with; a playlist entry's own one wins. */
    private val userAgent: String,
    private val wallClock: () -> Long = System::currentTimeMillis,
    /** Schemes the two services may use. Tests add `http` for a local server; the app never does. */
    private val serviceSchemes: Set<String> = HTTPS_ONLY,
) : StreamSigner {

    private val client: OkHttpClient = client.newBuilder().followSslRedirects(false).build()

    private class Remembered(val url: String, val reuseUntilMs: Long)

    private val remembered = object : LinkedHashMap<String, Remembered>(MAX_REMEMBERED, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Remembered>) = size > MAX_REMEMBERED
    }

    override suspend fun sign(address: StreamAlternative): SignResult {
        val key = keyOf(address)
        synchronized(remembered) { remembered[key] }
            ?.takeIf { wallClock() < it.reuseUntilMs }
            ?.let { return SignResult.Signed(it.url, fresh = false) }

        val headers = headersFor(address.headers)
        val metadataUrl = serviceUrl(address.url) ?: return failed(Stage.METADATA, Kind.INSECURE)
        val metadata = when (val answer = fetch(metadataUrl, headers)) {
            is Answer.Failed -> return failed(Stage.METADATA, answer.kind, answer.httpStatus)
            is Answer.Ok -> answer.json
        }
        if (metadata.flag("IsGeoBlocked") == true) return failed(Stage.METADATA, Kind.REGION_BLOCKED)
        if (metadata.flag("success") == false) return failed(Stage.METADATA, Kind.NOT_SUCCESSFUL)
        val source = SOURCE_FIELDS.firstNotNullOfOrNull { field -> metadata.text(field)?.let(::hlsAddress) }
            ?: return failed(Stage.METADATA, Kind.NO_STREAM_ADDRESS)

        val tokenBase = address.tokenUrl?.let(::serviceUrl) ?: return failed(Stage.TOKEN, Kind.INSECURE)
        val tokenUrl = tokenBase.newBuilder().addQueryParameter("url", source).build()
        val token = when (val answer = fetch(tokenUrl, headers)) {
            is Answer.Failed -> return failed(Stage.TOKEN, answer.kind, answer.httpStatus)
            is Answer.Ok -> answer.json
        }
        if (token.flag("Success") == false) return failed(Stage.TOKEN, Kind.NOT_SUCCESSFUL)
        val signed = token.text("Url")?.let(::hlsAddress) ?: return failed(Stage.TOKEN, Kind.INVALID_SIGNED_ADDRESS)

        reuseUntil(signed)?.let { until -> synchronized(remembered) { remembered[key] = Remembered(signed, until) } }
        return SignResult.Signed(signed, fresh = true)
    }

    override fun forget(address: StreamAlternative) {
        synchronized(remembered) { remembered.remove(keyOf(address)) }
    }

    private fun keyOf(address: StreamAlternative) =
        "${address.url}\n${address.tokenUrl}\n${address.headers.toSortedMap(String.CASE_INSENSITIVE_ORDER)}"

    private fun failed(stage: Stage, kind: Kind, httpStatus: Int? = null) =
        SignResult.Failed(SigningFailure(stage, kind, httpStatus))

    private fun serviceUrl(url: String): HttpUrl? = url.toHttpUrlOrNull()?.takeIf { it.scheme in serviceSchemes }

    /** [raw] when it is an https HLS address, as written: the services compare it byte for byte. */
    private fun hlsAddress(raw: String): String? {
        val url = raw.trim().takeIf { it.isNotEmpty() } ?: return null
        val parsed = url.toHttpUrlOrNull() ?: return null
        return url.takeIf { parsed.isHttps && parsed.encodedPath.endsWith(HLS_EXTENSION, ignoreCase = true) }
    }

    /** Until when [signed] may be reused, or null when it must not be. */
    private fun reuseUntil(signed: String): Long? {
        val now = wallClock()
        val expires = signed.toHttpUrlOrNull()?.queryParameter(EXPIRY_PARAMETER)?.toLongOrNull()
            ?.takeIf { it in 0..Long.MAX_VALUE / MILLIS_PER_SECOND }
            ?.times(MILLIS_PER_SECOND)
        val until = when {
            expires == null || expires > now + MAX_TRUSTED_LIFETIME_MS -> now + UNKNOWN_EXPIRY_REUSE_MS
            else -> expires - EXPIRY_MARGIN_MS
        }
        return until.takeIf { it > now }
    }

    private fun headersFor(entry: Map<String, String>): Headers {
        val headers = Headers.Builder()
        headers.addIfValid("Accept", "application/json")
        headers.addIfValid("User-Agent", entry.valueOf("User-Agent") ?: userAgent)
        entry.valueOf("Referer")?.let { referrer ->
            headers.addIfValid("Referer", referrer)
            originOf(referrer)?.let { headers.addIfValid("Origin", it) }
        }
        return headers.build()
    }

    private fun Map<String, String>.valueOf(name: String): String? =
        entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

    private fun Headers.Builder.addIfValid(name: String, value: String) {
        try {
            add(name, value)
        } catch (e: IllegalArgumentException) {
            // A playlist may carry characters a header can't; the request goes without it.
        }
    }

    private fun originOf(referrer: String): String? {
        val url = referrer.toHttpUrlOrNull() ?: return null
        val host = if (':' in url.host) "[${url.host}]" else url.host
        val port = if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":${url.port}"
        return "${url.scheme}://$host$port"
    }

    private suspend fun fetch(url: HttpUrl, headers: Headers): Answer {
        val call = client.newCall(Request.Builder().url(url).headers(headers).get().build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(failureOf(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        // Read here, on OkHttp's thread: the answer is small and bounded.
                        val answer = try {
                            read(response)
                        } catch (e: RuntimeException) {
                            Answer.Failed(Kind.INVALID_JSON)
                        }
                        continuation.resume(answer)
                    }
                },
            )
        }
    }

    private fun read(response: Response): Answer = response.use {
        when {
            // OkHttp follows any other redirect; one it returns leaves https.
            response.isRedirect || response.request.url.scheme !in serviceSchemes -> Answer.Failed(Kind.INSECURE)
            !response.isSuccessful -> Answer.Failed(Kind.HTTP, response.code)
            response.body.contentLength() > MAX_JSON_BYTES -> Answer.Failed(Kind.TOO_LARGE)
            else -> try {
                val body = LimitedInputStream(response.body.byteStream(), MAX_JSON_BYTES)
                val json = JsonReader(InputStreamReader(body, Charsets.UTF_8), maxStringLength = MAX_JSON_BYTES.toInt()).readValue()
                json.asObject()?.let(Answer::Ok) ?: Answer.Failed(Kind.INVALID_JSON)
            } catch (e: SizeLimitExceeded) {
                Answer.Failed(Kind.TOO_LARGE)
            } catch (e: JsonFormatException) {
                Answer.Failed(Kind.INVALID_JSON)
            } catch (e: IOException) {
                failureOf(e)
            }
        }
    }

    private fun failureOf(e: IOException): Answer.Failed =
        Answer.Failed(if (e is InterruptedIOException) Kind.TIMEOUT else Kind.NETWORK)

    private sealed interface Answer {
        class Ok(val json: Map<String, Any?>) : Answer
        class Failed(val kind: Kind, val httpStatus: Int? = null) : Answer
    }

    private class SizeLimitExceeded : IOException()

    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var total = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }

        private fun count(bytes: Int) {
            total += bytes
            if (total > limit) throw SizeLimitExceeded()
        }
    }

    companion object {
        /** A metadata or token answer is a few kilobytes; anything near this is not one. */
        const val MAX_JSON_BYTES = 256L * 1024

        /** A signed address is not reused this close to its expiry. */
        const val EXPIRY_MARGIN_MS = 5 * 60_000L

        /** Reuse of a signed address whose expiry is unknown, or implausibly far. */
        const val UNKNOWN_EXPIRY_REUSE_MS = 60_000L

        /** An expiry further away than this is not believed. */
        const val MAX_TRUSTED_LIFETIME_MS = 2 * 24 * 60 * 60_000L

        private val HTTPS_ONLY = setOf("https")
        private val SOURCE_FIELDS = listOf("VideoUrl", "VideoMobileUrl")
        private const val HLS_EXTENSION = ".m3u8"
        private const val EXPIRY_PARAMETER = "e"
        private const val MILLIS_PER_SECOND = 1_000L
        private const val MAX_REMEMBERED = 16
        private const val LOAD_FACTOR = 0.75f

        /** A member of [this] whatever the case of its name: the services' answers differ. */
        private fun Map<String, Any?>.member(name: String): Any? =
            this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        private fun Map<String, Any?>.text(name: String): String? = member(name) as? String

        /** Booleans come from the reader as their literal text; some services quote them. */
        private fun Map<String, Any?>.flag(name: String): Boolean? = when ((member(name) as? String)?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }
}
