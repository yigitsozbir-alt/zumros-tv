package tv.zumros.app.core.playlist

import java.net.URI
import java.net.URISyntaxException

object StreamUrls {
    val NETWORK_SCHEMES: Set<String> = setOf("http", "https")

    data class Parsed(val url: String, val userAgent: String?, val referrer: String?)

    /**
     * Returns an absolute, syntactically valid URL with an allowed scheme, or null.
     * A Kodi-style `|User-Agent=…&Referer=…` suffix is split off into request headers.
     */
    fun parse(raw: String, baseUrl: String?, allowedSchemes: Set<String>): Parsed? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val pipe = trimmed.indexOf('|')
        val urlPart = if (pipe >= 0) trimmed.substring(0, pipe).trim() else trimmed
        val headers = if (pipe >= 0) parseHeaderSuffix(trimmed.substring(pipe + 1)) else emptyMap()
        val url = resolve(urlPart, baseUrl, allowedSchemes) ?: return null
        return Parsed(
            url = url,
            userAgent = headers["user-agent"],
            referrer = headers["referer"] ?: headers["referrer"],
        )
    }

    fun resolve(raw: String, baseUrl: String?, allowedSchemes: Set<String>): String? {
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        val uri = try {
            URI(raw)
        } catch (e: URISyntaxException) {
            return null
        }
        val absolute = when {
            uri.isAbsolute -> uri
            baseUrl != null -> try {
                URI(baseUrl).resolve(uri)
            } catch (e: IllegalArgumentException) {
                return null
            } catch (e: URISyntaxException) {
                return null
            }
            else -> return null
        }
        val scheme = absolute.scheme?.lowercase() ?: return null
        if (scheme !in allowedSchemes) return null
        if (scheme in NETWORK_SCHEMES && absolute.host.isNullOrEmpty()) return null
        return absolute.toString()
    }

    /** Scheme and host only: paths and queries often carry account tokens. */
    fun redact(url: String): String {
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return "<invalid url>"
        }
        val scheme = uri.scheme ?: return "<relative url>"
        val host = uri.host ?: return "$scheme:…"
        return "$scheme://$host/…"
    }

    private fun parseHeaderSuffix(suffix: String): Map<String, String> =
        suffix.split('&')
            .mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) null else pair.substring(0, eq).trim().lowercase() to pair.substring(eq + 1).trim()
            }
            .filter { it.second.isNotEmpty() }
            .toMap()
}
