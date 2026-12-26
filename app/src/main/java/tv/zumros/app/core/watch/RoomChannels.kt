package tv.zumros.app.core.watch

import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playlist.Channel
import java.text.Normalizer

/** Finds a room's channel in this device's own list, and says what a room may know of one. */
object RoomChannels {

    /** The name and the guide id, and only where they look like one: the server refuses anything else. */
    fun of(channel: Channel): RoomChannel =
        RoomChannel(name = channel.name.trim().take(MAX_NAME), tvgId = channel.tvgId?.takeIf { TVG_ID.matches(it) })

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
        return best(lineup, playingKey) { plainName(channels[it].name) == name }
    }

    fun sameName(a: RoomChannel, b: RoomChannel): Boolean = plainName(a.name).let { it.isNotEmpty() && it == plainName(b.name) }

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
        for (c in Normalizer.normalize(name, Normalizer.Form.NFC)) {
            folded.append(if (c == 'I' || c == 'İ' || c == 'ı') 'i' else c.lowercaseChar())
        }
        val words = folded.split(SPACES).filter { it.isNotEmpty() }
        return (if (words.size > 1 && words.last() in QUALITY) words.dropLast(1) else words).joinToString(" ")
    }

    private const val MAX_NAME = 80
    private val TVG_ID = Regex("^[A-Za-z0-9._+-]{1,64}(?:@[A-Za-z0-9]{1,32})?$")
    private val SPACES = Regex("\\s+")
    private val QUALITY = setOf("hd", "fhd", "uhd", "4k", "sd")
}
