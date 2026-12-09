package tv.zumros.app.core.channels

import tv.zumros.app.core.playlist.M3uParser
import tv.zumros.app.core.playlist.Playlist
import java.util.BitSet

sealed interface Category {
    data object All : Category
    data object Favorites : Category
    data object Hidden : Category
    data class Group(val name: String) : Category
}

data class CategoryCount(val category: Category, val count: Int)

/**
 * The user's customisations, keyed by channel key so they survive playlist refreshes.
 * [numbers] is empty until the user first changes a number or the order; until then the
 * playlist's own numbering applies. [backups] lists each channel's linked backups in order.
 */
data class LineupPrefs(
    val numbers: Map<String, Int> = emptyMap(),
    val favorites: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val backups: Map<String, List<StreamBackup>> = emptyMap(),
)

/**
 * The playlist as the user arranged it: a unique number per channel, favorites and hidden
 * channels. Immutable; every edit returns a new lineup. Edits copy flat arrays rather than
 * allocating per channel, so holding a remote key on a 20 000-channel list stays cheap.
 *
 * Numbering rules:
 * - Numbers are unique, from 1 to [MAX_NUMBER]. Gaps are allowed.
 * - Giving a channel a number held by another channel shifts that channel and its
 *   consecutive neighbours one step towards the number the moved channel left, stopping at
 *   the first free number. In a gapless list this is a plain "move to position".
 * - Moving up or down a list swaps numbers with the neighbour in that list.
 * - Once customised, numbers stay with channel keys across refreshes: new channels go after
 *   the highest number, and a missing channel's number stays reserved until it returns or
 *   another channel is given that number.
 */
class Lineup private constructor(
    val playlist: Playlist,
    private val numbers: IntArray,
    /** Playlist indices sorted by number. */
    private val order: IntArray,
    private val flags: ByteArray,
    val customNumbering: Boolean,
    private val reserved: Map<String, Int>,
    private val absentFavorites: Set<String>,
    private val absentHidden: Set<String>,
    private val groups: GroupIndex,
    /** Kept for missing channels too, like favorites; small, since each one is added by hand. */
    private val backups: Map<String, List<StreamBackup>>,
) {
    val size: Int get() = numbers.size

    fun numberAt(index: Int): Int = numbers[index]

    fun isFavorite(index: Int): Boolean = flags[index].toInt() and FAVORITE != 0

    fun isHidden(index: Int): Boolean = flags[index].toInt() and HIDDEN != 0

    fun numberOfKey(key: String): Int? = playlist.indexOfKey(key).takeIf { it >= 0 }?.let { numbers[it] }

    fun view(category: Category): ChannelView = when (category) {
        Category.All -> filtered { !isHidden(it) }
        Category.Favorites -> filtered { !isHidden(it) && isFavorite(it) }
        Category.Hidden -> filtered { isHidden(it) }
        is Category.Group -> {
            val id = groups.idOf(category.name)
            if (id < 0) ChannelView(this, IntArray(0)) else filtered { !isHidden(it) && groups.groupOf(it) == id }
        }
    }

    /** Visible counts per category: All, Favorites, groups in playlist order (non-empty only), then Hidden if any. */
    fun categories(): List<CategoryCount> {
        var visible = 0
        var favorites = 0
        var hidden = 0
        val perGroup = IntArray(groups.names.size)
        for (index in order) {
            if (isHidden(index)) {
                hidden++
                continue
            }
            visible++
            if (isFavorite(index)) favorites++
            val group = groups.groupOf(index)
            if (group >= 0) perGroup[group]++
        }
        return buildList {
            add(CategoryCount(Category.All, visible))
            add(CategoryCount(Category.Favorites, favorites))
            groups.names.forEachIndexed { id, name -> if (perGroup[id] > 0) add(CategoryCount(Category.Group(name), perGroup[id])) }
            if (hidden > 0) add(CategoryCount(Category.Hidden, hidden))
        }
    }

    fun toggleFavorite(key: String): Lineup {
        val index = playlist.indexOfKey(key)
        if (index < 0) return this
        return withFlags(flags.copyOf().also { it[index] = (it[index].toInt() xor FAVORITE).toByte() })
    }

    fun setHidden(key: String, hidden: Boolean): Lineup {
        val index = playlist.indexOfKey(key)
        if (index < 0 || isHidden(index) == hidden) return this
        return withFlags(flags.copyOf().also { it[index] = (it[index].toInt() xor HIDDEN).toByte() })
    }

    fun backupsOf(key: String): List<StreamBackup> = backups[key].orEmpty()

    /**
     * Links [backup] to the channel [key]. Unchanged for an unknown channel, a link to itself
     * or to an entry not in the playlist, a duplicate, or a channel that already has
     * [StreamBackup.MAX_PER_CHANNEL].
     */
    fun addBackup(key: String, backup: StreamBackup): Lineup {
        if (playlist.indexOfKey(key) < 0) return this
        if (backup is StreamBackup.Entry && (backup.key == key || playlist.indexOfKey(backup.key) < 0)) return this
        val current = backupsOf(key)
        if (backup in current || current.size >= StreamBackup.MAX_PER_CHANNEL) return this
        return withBackups(backups + (key to current + backup))
    }

    fun removeBackup(key: String, backup: StreamBackup): Lineup {
        val current = backupsOf(key)
        if (backup !in current) return this
        val rest = current - backup
        return withBackups(if (rest.isEmpty()) backups - key else backups + (key to rest))
    }

    /**
     * Playlist indices of entries that may be the same channel as [key], in number order:
     * the same `tvg-id`, or the same name apart from case, punctuation and quality words.
     * Only shown to the user to confirm; never linked on their own.
     */
    fun backupSuggestions(key: String, limit: Int = MAX_SUGGESTIONS): List<Int> {
        val index = playlist.indexOfKey(key)
        if (index < 0) return emptyList()
        val channels = playlist.channels
        val channel = channels[index]
        val tvgId = channel.tvgId?.takeIf { it.isNotBlank() }
        val name = StreamBackup.foldName(channel.name)
        val linked = backupsOf(key).mapNotNullTo(HashSet()) { (it as? StreamBackup.Entry)?.key }
        val found = ArrayList<Int>()
        for (candidate in order) {
            if (candidate == index) continue
            val other = channels[candidate]
            if (other.key in linked) continue
            val sameId = tvgId != null && other.tvgId == tvgId
            if (sameId || (name.isNotEmpty() && StreamBackup.foldName(other.name) == name)) {
                found += candidate
                if (found.size >= limit) break
            }
        }
        return found
    }

    fun swapNumbers(keyA: String, keyB: String): Lineup {
        val a = playlist.indexOfKey(keyA)
        val b = playlist.indexOfKey(keyB)
        if (a < 0 || b < 0 || a == b) return this
        val positionA = orderPositionOf(numbers[a])
        val positionB = orderPositionOf(numbers[b])
        val newNumbers = numbers.copyOf().also {
            it[a] = numbers[b]
            it[b] = numbers[a]
        }
        val newOrder = order.copyOf().also {
            it[positionA] = b
            it[positionB] = a
        }
        return copy(numbers = newNumbers, order = newOrder, reserved = reserved)
    }

    /** Moves [key] by [delta] places within [category]'s list, swapping numbers; unchanged at either end. */
    fun moveInList(category: Category, key: String, delta: Int): Lineup {
        val view = view(category)
        val position = view.positionOf(key)
        val target = position + delta
        if (position < 0 || target !in 0 until view.size) return this
        return swapNumbers(key, view.keyAt(target))
    }

    fun assignNumber(key: String, number: Int): Lineup {
        require(number in 1..MAX_NUMBER) { "channel number out of range" }
        val index = playlist.indexOfKey(key)
        if (index < 0) return this
        val old = numbers[index]
        if (number == old) return this

        val newNumbers = numbers.copyOf()
        val step = if (number < old) 1 else -1
        var current = number
        while (true) {
            val occupant = occupantOf(current)
            if (occupant < 0 || occupant == index) break
            newNumbers[occupant] = current + step
            current += step
        }
        newNumbers[index] = number

        val (low, high) = if (step > 0) number to current else current to number
        val newReserved = reserved.filterValues { it !in low..high }
        return copy(numbers = newNumbers, order = reinsert(index, newNumbers), reserved = newReserved)
    }

    /** Back to the playlist's own numbering; favorites and hidden channels stay. */
    fun resetNumbering(): Lineup = build(playlist, toPrefs().copy(numbers = emptyMap()))

    fun toPrefs(): LineupPrefs {
        val channels = playlist.channels
        val numberMap = if (customNumbering) {
            HashMap<String, Int>((size + reserved.size) * 2).apply {
                putAll(reserved)
                for (index in numbers.indices) put(channels[index].key, numbers[index])
            }
        } else {
            emptyMap()
        }
        val favorites = HashSet<String>(absentFavorites)
        val hidden = HashSet<String>(absentHidden)
        for (index in flags.indices) {
            if (isFavorite(index)) favorites += channels[index].key
            if (isHidden(index)) hidden += channels[index].key
        }
        return LineupPrefs(numberMap, favorites, hidden, backups)
    }

    internal fun filtered(include: (index: Int) -> Boolean): ChannelView {
        val result = IntArray(order.size)
        var count = 0
        for (index in order) if (include(index)) result[count++] = index
        return ChannelView(this, if (count == result.size) result else result.copyOf(count))
    }

    private fun occupantOf(number: Int): Int {
        val position = orderPositionOf(number)
        return if (position >= 0) order[position] else -1
    }

    /** Binary search of [order] by number; -1 when no channel has [number]. */
    private fun orderPositionOf(number: Int): Int {
        var low = 0
        var high = order.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val value = numbers[order[mid]]
            when {
                value < number -> low = mid + 1
                value > number -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    /** [order] with [index] moved to its place under [newNumbers]; the others keep their relative order. */
    private fun reinsert(index: Int, newNumbers: IntArray): IntArray {
        val without = IntArray(order.size - 1)
        var count = 0
        for (i in order) if (i != index) without[count++] = i
        var low = 0
        var high = without.size
        val number = newNumbers[index]
        while (low < high) {
            val mid = (low + high) ushr 1
            if (newNumbers[without[mid]] < number) low = mid + 1 else high = mid
        }
        return IntArray(order.size).also {
            System.arraycopy(without, 0, it, 0, low)
            it[low] = index
            System.arraycopy(without, low, it, low + 1, without.size - low)
        }
    }

    private fun withFlags(newFlags: ByteArray) = Lineup(
        playlist, numbers, order, newFlags, customNumbering, reserved, absentFavorites, absentHidden, groups, backups,
    )

    private fun withBackups(newBackups: Map<String, List<StreamBackup>>) = Lineup(
        playlist, numbers, order, flags, customNumbering, reserved, absentFavorites, absentHidden, groups, newBackups,
    )

    private fun copy(numbers: IntArray, order: IntArray, reserved: Map<String, Int>) = Lineup(
        playlist, numbers, order, flags, customNumbering = true, reserved, absentFavorites, absentHidden, groups, backups,
    )

    companion object {
        const val MAX_NUMBER = M3uParser.MAX_CHANNEL_NUMBER

        /** Customisations kept for channels missing from the playlist, per kind. */
        const val MAX_ABSENT_ENTRIES = 2_000

        const val MAX_SUGGESTIONS = 8

        private const val FAVORITE = 1
        private const val HIDDEN = 2

        fun build(playlist: Playlist, prefs: LineupPrefs = LineupPrefs()): Lineup {
            val channels = playlist.channels
            val size = channels.size
            require(size <= MAX_NUMBER) { "too many channels" }

            val flags = ByteArray(size)
            for (index in 0 until size) {
                val key = channels[index].key
                var flag = 0
                if (key in prefs.favorites) flag = flag or FAVORITE
                if (key in prefs.hidden) flag = flag or HIDDEN
                flags[index] = flag.toByte()
            }

            val numbers = IntArray(size)
            val taken = BitSet()
            val custom = prefs.numbers.isNotEmpty()
            val reserved = LinkedHashMap<String, Int>()
            if (custom) {
                for (index in 0 until size) {
                    val saved = prefs.numbers[channels[index].key] ?: continue
                    if (saved in 1..MAX_NUMBER && !taken[saved]) {
                        numbers[index] = saved
                        taken.set(saved)
                    }
                }
                val reservable = minOf(MAX_ABSENT_ENTRIES, MAX_NUMBER - size)
                for ((key, saved) in prefs.numbers) {
                    if (reserved.size >= reservable) break
                    if (saved in 1..MAX_NUMBER && !taken[saved] && playlist.indexOfKey(key) < 0) {
                        reserved[key] = saved
                        taken.set(saved)
                    }
                }
            } else {
                for (index in 0 until size) {
                    val chno = channels[index].chno ?: continue
                    if (chno in 1..MAX_NUMBER && !taken[chno]) {
                        numbers[index] = chno
                        taken.set(chno)
                    }
                }
            }
            numberTheRest(numbers, taken)

            return Lineup(
                playlist = playlist,
                numbers = numbers,
                order = sortByNumber(numbers),
                flags = flags,
                customNumbering = custom,
                reserved = reserved,
                absentFavorites = prefs.favorites.absentFrom(playlist),
                absentHidden = prefs.hidden.absentFrom(playlist),
                groups = GroupIndex(playlist),
                backups = prefs.backups.sanitized(),
            )
        }

        private fun Map<String, List<StreamBackup>>.sanitized(): Map<String, List<StreamBackup>> {
            if (isEmpty()) return emptyMap()
            val result = LinkedHashMap<String, List<StreamBackup>>()
            for ((key, list) in this) {
                val kept = list.asSequence()
                    .filter { it !is StreamBackup.Entry || it.key != key }
                    .distinct()
                    .take(StreamBackup.MAX_PER_CHANNEL)
                    .toList()
                if (kept.isNotEmpty()) result[key] = kept
            }
            return result
        }

        /** Unnumbered channels (0) follow the highest number in playlist order, then fill gaps if that runs out. */
        private fun numberTheRest(numbers: IntArray, taken: BitSet) {
            var next = maxOf(taken.length(), 1)
            for (index in numbers.indices) {
                if (numbers[index] != 0) continue
                if (next > MAX_NUMBER) next = taken.nextClearBit(1)
                numbers[index] = next
                taken.set(next)
                next = if (next >= taken.length() - 1) next + 1 else taken.nextClearBit(next)
            }
        }

        private fun sortByNumber(numbers: IntArray): IntArray {
            if (numbers.isEmpty()) return IntArray(0)
            val slots = IntArray(numbers.max() + 1) { -1 }
            numbers.forEachIndexed { index, number -> slots[number] = index }
            val order = IntArray(numbers.size)
            var count = 0
            for (index in slots) if (index >= 0) order[count++] = index
            return order
        }

        private fun Set<String>.absentFrom(playlist: Playlist): Set<String> {
            if (isEmpty()) return emptySet()
            val absent = HashSet<String>()
            for (key in this) {
                if (absent.size >= MAX_ABSENT_ENTRIES) break
                if (playlist.indexOfKey(key) < 0) absent += key
            }
            return absent
        }
    }
}

/** A filtered, number-ordered list of a lineup's channels, by position. */
class ChannelView internal constructor(private val lineup: Lineup, private val indices: IntArray) {
    val size: Int get() = indices.size

    /** The channel's index in the playlist. */
    fun indexAt(position: Int): Int = indices[position]

    fun keyAt(position: Int): String = lineup.playlist.channels[indices[position]].key

    fun numberAt(position: Int): Int = lineup.numberAt(indices[position])

    fun positionOf(key: String): Int {
        val index = lineup.playlist.indexOfKey(key)
        return if (index < 0) -1 else indices.indexOf(index)
    }

    /**
     * The position channel up ([delta] > 0) or down lands on, wrapping around; -1 for an
     * empty list. From a channel outside the list it goes to the nearest one by number.
     */
    fun step(fromKey: String?, delta: Int): Int {
        if (size == 0) return -1
        val position = fromKey?.let(::positionOf) ?: -1
        if (position >= 0) return Math.floorMod(position + delta, size)
        val number = fromKey?.let(lineup::numberOfKey) ?: return if (delta >= 0) 0 else size - 1
        return if (delta >= 0) {
            (0 until size).firstOrNull { numberAt(it) > number } ?: 0
        } else {
            (size - 1 downTo 0).firstOrNull { numberAt(it) < number } ?: (size - 1)
        }
    }
}

/** Groups in playlist order and each channel's group id (-1 for none). Depends only on the playlist. */
private class GroupIndex(playlist: Playlist) {
    val names: List<String>
    private val ids: IntArray
    private val idByName: Map<String, Int>

    init {
        val byName = LinkedHashMap<String, Int>()
        ids = IntArray(playlist.size) { index ->
            val group = playlist.channels[index].group ?: return@IntArray -1
            byName.getOrPut(group) { byName.size }
        }
        idByName = byName
        names = byName.keys.toList()
    }

    fun groupOf(index: Int): Int = ids[index]

    fun idOf(name: String): Int = idByName[name] ?: -1
}
