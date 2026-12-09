package tv.zumros.app.core.channels

import tv.zumros.app.core.playlist.Playlist
import java.text.Normalizer
import java.util.Locale

/**
 * Channel search by name and number, case- and accent-insensitive. Folded names are built
 * once per playlist, on first use; call [find] off the main thread.
 */
class ChannelSearch {

    @Volatile
    private var cache: Pair<Playlist, Array<String>>? = null

    /** Visible channels, in number order, whose name holds every word of [query] or whose number starts with it. */
    fun find(lineup: Lineup, query: String): ChannelView {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return lineup.filtered { false }
        val digits = query.trim().takeIf { text -> text.all { it in '0'..'9' } }
        val names = foldedNames(lineup.playlist)
        return lineup.filtered { index ->
            !lineup.isHidden(index) &&
                (words.all { names[index].contains(it) } || digits != null && lineup.numberAt(index).toString().startsWith(digits))
        }
    }

    private fun foldedNames(playlist: Playlist): Array<String> {
        cache?.let { (cached, names) -> if (cached === playlist) return names }
        val names = Array(playlist.size) { fold(playlist.channels[it].name) }
        cache = playlist to names
        return names
    }

    companion object {
        /** Lower case, accents removed, Turkish dotless i folded to i, runs of spaces collapsed. */
        fun fold(text: String): String {
            val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT).replace('ı', 'i'), Normalizer.Form.NFD)
            val folded = StringBuilder(decomposed.length)
            var pendingSpace = false
            for (c in decomposed) {
                when {
                    Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                    c.isWhitespace() -> pendingSpace = folded.isNotEmpty()
                    else -> {
                        if (pendingSpace) folded.append(' ')
                        pendingSpace = false
                        folded.append(c)
                    }
                }
            }
            return folded.toString()
        }
    }
}
