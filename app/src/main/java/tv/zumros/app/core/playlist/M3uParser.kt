package tv.zumros.app.core.playlist

import java.io.BufferedReader
import java.io.Reader

sealed interface M3uParseResult {
    data class ChannelList(val playlist: Playlist) : M3uParseResult

    /** The file is itself an HLS master or media playlist: one stream, not a channel list. */
    data object HlsStream : M3uParseResult
}

/**
 * Streaming, lenient M3U/M3U8 channel-list parser. Malformed entries are counted
 * and skipped; nothing here throws on bad input except the reader's own IOException.
 */
class M3uParser(
    private val allowedSchemes: Set<String> = StreamUrls.NETWORK_SCHEMES,
    private val maxChannels: Int = DEFAULT_MAX_CHANNELS,
    private val maxLineLength: Int = DEFAULT_MAX_LINE_LENGTH,
) {

    fun parse(reader: Reader, baseUrl: String? = null): M3uParseResult {
        val lines = reader as? BufferedReader ?: BufferedReader(reader)
        val entries = ArrayList<Entry>()
        val epgUrls = LinkedHashSet<String>()
        var pending: Pending? = null
        var skipped = 0
        var truncated = false
        var first = true

        while (true) {
            var line = lines.readLine() ?: break
            if (first) {
                line = line.removePrefix(BYTE_ORDER_MARK)
                first = false
            }
            if (line.length > maxLineLength) {
                if (pending != null || !line.trimStart().startsWith("#")) skipped++
                pending = null
                continue
            }
            line = line.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTM3U", ignoreCase = true) ->
                    epgUrls += headerEpgUrls(line)

                line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) ||
                    line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) ->
                    if (entries.isEmpty()) return M3uParseResult.HlsStream

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    if (pending?.hasExtInf == true) skipped++
                    pending = parseExtInf(line, carried = pending)
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val group = line.substring("#EXTGRP:".length).trim()
                    pending = (pending ?: Pending()).also { if (group.isNotEmpty()) it.extGroup = group }
                }

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) ->
                    pending = (pending ?: Pending()).also { applyVlcOption(it, line.substring("#EXTVLCOPT:".length)) }

                line.startsWith("#KODIPROP:", ignoreCase = true) -> {
                    val property = line.substring("#KODIPROP:".length).lowercase()
                    if ("license_type" in property || "license_key" in property) {
                        pending = (pending ?: Pending()).also { it.drmProtected = true }
                    }
                }

                line.startsWith("#") -> Unit

                else -> {
                    val entry = pending ?: Pending()
                    pending = null
                    val parsed = StreamUrls.parse(line, baseUrl, allowedSchemes)
                    if (parsed == null || !entry.signable(parsed.url)) {
                        skipped++
                    } else {
                        entries += Entry(entry, parsed)
                        if (entries.size >= maxChannels) {
                            truncated = generateSequence { lines.readLine() }
                                .any { it.isNotBlank() && !it.trimStart().startsWith("#") }
                            break
                        }
                    }
                }
            }
        }
        if (pending?.hasExtInf == true) skipped++

        return M3uParseResult.ChannelList(
            Playlist(
                channels = buildChannels(entries),
                epgUrls = epgUrls.toList(),
                skippedEntries = skipped,
                truncated = truncated,
            ),
        )
    }

    private fun headerEpgUrls(line: String): List<String> {
        val attributes = parseAttributes(line.substring(EXTM3U_TAG_LENGTH))
        return EPG_HEADER_KEYS
            .mapNotNull { attributes[it] }
            .flatMap { it.split(',') }
            .mapNotNull { StreamUrls.resolve(it.trim(), baseUrl = null, StreamUrls.NETWORK_SCHEMES) }
    }

    private fun parseExtInf(line: String, carried: Pending?): Pending {
        val body = line.substringAfter(':', missingDelimiterValue = "")
        val comma = firstCommaOutsideQuotes(body)
        val head = if (comma >= 0) body.substring(0, comma) else body
        val title = if (comma >= 0) body.substring(comma + 1).trim() else ""
        val attributes = parseAttributes(head)
        val pending = if (carried != null && !carried.hasExtInf) carried else Pending()
        pending.hasExtInf = true
        pending.title = title
        pending.tvgId = attributes["tvg-id"]?.takeIf { it.isNotBlank() }
        pending.tvgName = attributes["tvg-name"]?.takeIf { it.isNotBlank() }
        pending.logoUrl = attributes["tvg-logo"]?.let {
            StreamUrls.resolve(it.trim(), baseUrl = null, StreamUrls.NETWORK_SCHEMES)
        }
        pending.groupTitle = attributes["group-title"]?.trim()?.takeIf { it.isNotEmpty() }
        pending.chno = (attributes["tvg-chno"] ?: attributes["channel-number"])
            ?.trim()?.toIntOrNull()?.takeIf { it in 1..MAX_CHANNEL_NUMBER }
        pending.tokenAttribute = attributes[TOKEN_URL_ATTRIBUTE]
        return pending
    }

    private fun applyVlcOption(pending: Pending, option: String) {
        val eq = option.indexOf('=')
        if (eq <= 0) return
        val value = option.substring(eq + 1).trim().takeIf { it.isNotEmpty() } ?: return
        when (option.substring(0, eq).trim().lowercase()) {
            "http-user-agent" -> pending.userAgent = value
            "http-referrer", "http-referer" -> pending.referrer = value
        }
    }

    private fun buildChannels(entries: List<Entry>): List<Channel> {
        val tvgIdCounts = HashMap<String, Int>()
        entries.forEach { entry -> entry.pending.tvgId?.let { tvgIdCounts.merge(it, 1, Int::plus) } }
        val usedKeys = HashSet<String>(entries.size * 2)
        return entries.mapIndexed { index, entry ->
            val p = entry.pending
            val baseKey = p.tvgId?.takeIf { tvgIdCounts[it] == 1 }?.let { "id:$it" } ?: "url:${entry.url.url}"
            var key = baseKey
            var suffix = 2
            while (!usedKeys.add(key)) key = "$baseKey#${suffix++}"
            Channel(
                key = key,
                number = index + 1,
                name = p.title.ifBlank { p.tvgName.orEmpty() },
                group = p.groupTitle ?: p.extGroup,
                logoUrl = p.logoUrl,
                streamUrl = entry.url.url,
                tvgId = p.tvgId,
                tvgName = p.tvgName,
                userAgent = p.userAgent ?: entry.url.userAgent,
                referrer = p.referrer ?: entry.url.referrer,
                drmProtected = p.drmProtected,
                chno = p.chno,
                tokenUrl = p.tokenUrl(),
            )
        }
    }

    private class Pending {
        var hasExtInf = false
        var title = ""
        var tvgId: String? = null
        var tvgName: String? = null
        var logoUrl: String? = null
        var groupTitle: String? = null
        var extGroup: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        var drmProtected = false
        var chno: Int? = null

        /** As written; see [TOKEN_URL_ATTRIBUTE]. */
        var tokenAttribute: String? = null

        fun tokenUrl(): String? = tokenAttribute?.let { StreamUrls.resolve(it.trim(), baseUrl = null, HTTPS) }

        /** An entry to be signed is kept only when both its services are reached over https. */
        fun signable(streamUrl: String): Boolean =
            tokenAttribute == null || (tokenUrl() != null && streamUrl.startsWith("https://", ignoreCase = true))
    }

    private class Entry(val pending: Pending, val url: StreamUrls.Parsed)

    companion object {
        const val DEFAULT_MAX_CHANNELS = 20_000
        const val DEFAULT_MAX_LINE_LENGTH = 8 * 1024

        /** Highest channel number the app shows or accepts: five digits on a remote. */
        const val MAX_CHANNEL_NUMBER = 99_999

        /**
         * The token service of an entry the broadcaster's services must sign before it plays; the
         * entry's own address is then the player's metadata service (`WebPlayerSigner`).
         */
        const val TOKEN_URL_ATTRIBUTE = "zumros-token-url"

        private val HTTPS = setOf("https")
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private const val EXTM3U_TAG_LENGTH = 7
        private val EPG_HEADER_KEYS = listOf("url-tvg", "x-tvg-url", "tvg-url")
        private val ATTRIBUTE = Regex("""([A-Za-z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"',]+))""")

        internal fun parseAttributes(text: String): Map<String, String> {
            val result = HashMap<String, String>()
            for (match in ATTRIBUTE.findAll(text)) {
                val (name, doubleQuoted, singleQuoted, bare) = match.destructured
                result[name.lowercase()] = when {
                    match.groups[2] != null -> doubleQuoted
                    match.groups[3] != null -> singleQuoted
                    else -> bare
                }
            }
            return result
        }

        /** A quote only opens after `=`, so apostrophes in bare values don't hide the title comma. */
        internal fun firstCommaOutsideQuotes(text: String): Int {
            var quote: Char? = null
            for (i in text.indices) {
                val c = text[i]
                when {
                    quote != null -> if (c == quote) quote = null
                    (c == '"' || c == '\'') && i > 0 && text[i - 1] == '=' -> quote = c
                    c == ',' -> return i
                }
            }
            return -1
        }
    }
}
