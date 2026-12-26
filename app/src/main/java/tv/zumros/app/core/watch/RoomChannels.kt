package tv.zumros.app.core.watch

import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playlist.Channel
import java.text.Normalizer

/** Finds a room's channel in this device's own list, and says what a room may know of one. */
object RoomChannels {

    /**
     * The name, and the guide id where it is one the server takes: some lists put an address or
     * an account's number there, and the name alone is enough to share the channel.
     */
    fun of(channel: Channel): RoomChannel =
        named(channel.name).copy(tvgId = channel.tvgId?.takeIf { TVG_ID.matches(it) && !NO_GUIDE_ID.containsMatchIn(it) })

    fun named(name: String): RoomChannel = RoomChannel(shared(name).trim())

    /** What of a long name a room gets, an event's with its match and hour perhaps: the server takes no more. */
    private fun shared(name: String): String =
        if (name.length <= MAX_NAME) name else name.trim().take(MAX_NAME).trimEnd { it.isWhitespace() || it.isHighSurrogate() }

    /**
     * The index in [lineup] of the channel the room means, or -1: by its guide id, else by its
     * name. Of several, the one playing stays, then the shown one with the smallest number: the
     * viewer's own numbers decide, and a hidden entry is used only when there is no other.
     */
    fun find(lineup: Lineup, wanted: RoomChannel, playingKey: String?): Int {
        val channels = lineup.playlist.channels
        val byId = wanted.tvgId?.let { id -> best(lineup, playingKey) { channels[it].tvgId == id } } ?: -1
        if (byId >= 0) return byId
        val name = plainName(wanted.name)
        if (name.isEmpty()) return -1
        return best(lineup, playingKey) { isNamed(shared(channels[it].name), name) }
    }

    fun sameName(a: RoomChannel, b: RoomChannel): Boolean = plainName(a.name).let { it.isNotEmpty() && isNamed(b.name, it) }

    private inline fun best(lineup: Lineup, playingKey: String?, matches: (Int) -> Boolean): Int {
        var best = -1
        for (index in 0 until lineup.size) {
            if (!matches(index)) continue
            if (lineup.playlist.channels[index].key == playingKey) return index
            val better = best < 0 ||
                (lineup.isHidden(best) && !lineup.isHidden(index)) ||
                (lineup.isHidden(best) == lineup.isHidden(index) && lineup.numberAt(index) < lineup.numberAt(best))
            if (better) best = index
        }
        return best
    }

    /**
     * A name as two lists may both have it: letter case, the Turkish i's, spacing and one quality
     * mark at the end do not tell channels apart.
     */
    internal fun plainName(name: String): String {
        val folded = StringBuilder(name.length)
        for (c in Normalizer.normalize(name, Normalizer.Form.NFC)) folded.append(if (c.isWhitespace()) ' ' else fold(c))
        val words = folded.split(' ').filter { it.isNotEmpty() }
        return (if (words.size > 1 && words.last() in QUALITY) words.dropLast(1) else words).joinToString(" ")
    }

    /**
     * Whether [plainName] of [name] is [plain]. A list may hold tens of thousands of names and is
     * searched on the main thread, so this stops at the first letter that differs and copies nothing.
     */
    internal fun isNamed(name: String, plain: String): Boolean {
        var found = 0
        var words = 0
        var qualityLast = false
        var at = 0
        while (true) {
            while (at < name.length && name[at].isWhitespace()) at++
            if (at == name.length) return found == plain.length && !(words > 1 && qualityLast)
            var end = at
            var marks = false
            while (end < name.length && !name[end].isWhitespace()) marks = name[end++] >= FIRST_MARK || marks
            // Composing can change this word: rare enough to be compared in full.
            if (marks && !Normalizer.isNormalized(name, Normalizer.Form.NFC)) return plainName(name) == plain
            qualityLast = isQuality(name, at, end)
            if (found == plain.length) return qualityLast && (end until name.length).all { name[it].isWhitespace() }
            if (words > 0 && plain[found++] != ' ') return false
            while (at < end) if (found == plain.length || fold(name[at++]) != plain[found++]) return false
            words++
        }
    }

    private fun fold(c: Char): Char = if (c == 'I' || c == 'İ' || c == 'ı') 'i' else c.lowercaseChar()

    private fun isQuality(name: String, from: Int, to: Int): Boolean =
        to - from <= QUALITY_MAX && QUALITY.any { mark -> mark.length == to - from && mark.indices.all { fold(name[from + it]) == mark[it] } }

    private const val MAX_NAME = 80
    private val TVG_ID = Regex("^[A-Za-z0-9._+-]{1,64}(?:@[A-Za-z0-9]{1,32})?$")

    /** An address, or a number long enough to be an account's: the server refuses them (`shared-text.ts`). */
    private val NO_GUIDE_ID = Regex("[0-9]{8}|www\\.|\\b[0-9]{1,3}(?:\\.[0-9]{1,3}){3}\\b", RegexOption.IGNORE_CASE)
    private val QUALITY = arrayOf("hd", "fhd", "uhd", "4k", "sd")
    private const val QUALITY_MAX = 3

    /** Unicode's first combining mark. No character before it is changed by composing. */
    private const val FIRST_MARK = '\u0300'
}
