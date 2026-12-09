package tv.zumros.app.core.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import kotlin.random.Random

class LineupTest {

    private fun channel(n: Int, group: String? = "G", chno: Int? = null, key: String = "id:c$n") = Channel(
        key = key,
        number = n,
        name = "Channel $n",
        group = group,
        logoUrl = null,
        streamUrl = "https://live.example.com/$n.m3u8",
        tvgId = null,
        tvgName = null,
        userAgent = null,
        referrer = null,
        drmProtected = false,
        chno = chno,
    )

    private fun playlist(channels: List<Channel>) = Playlist(channels, epgUrls = emptyList(), skippedEntries = 0, truncated = false)

    private fun playlistOf(count: Int) = playlist((1..count).map { channel(it) })

    private fun key(n: Int) = "id:c$n"

    /** Keys and numbers of [category], in list order. */
    private fun Lineup.listed(category: Category = Category.All): List<Pair<String, Int>> {
        val view = view(category)
        return (0 until view.size).map { view.keyAt(it) to view.numberAt(it) }
    }

    private fun Lineup.numbers(): Map<String, Int> = listed().toMap()

    private fun assertUniqueNumbers(lineup: Lineup) {
        val all = (0 until lineup.size).map { lineup.numberAt(it) }
        assertEquals("duplicate numbers: $all", all.size, all.toSet().size)
    }

    // --- Default numbering ---

    @Test
    fun `without customisation channels are numbered in playlist order`() {
        val lineup = Lineup.build(playlistOf(3))

        assertEquals(listOf(key(1) to 1, key(2) to 2, key(3) to 3), lineup.listed())
        assertFalse(lineup.customNumbering)
    }

    @Test
    fun `the playlist's own channel numbers are used, and unnumbered channels follow the highest`() {
        val lineup = Lineup.build(playlist(listOf(channel(1, chno = 101), channel(2, chno = 5), channel(3), channel(4, chno = 102))))

        assertEquals(listOf(key(2) to 5, key(1) to 101, key(4) to 102, key(3) to 103), lineup.listed())
    }

    @Test
    fun `duplicate playlist numbers keep the first channel and move the others to the end`() {
        val lineup = Lineup.build(playlist(listOf(channel(1, chno = 7), channel(2, chno = 7), channel(3, chno = 8))))

        assertEquals(listOf(key(1) to 7, key(3) to 8, key(2) to 9), lineup.listed())
        assertUniqueNumbers(lineup)
    }

    // --- Custom numbers ---

    @Test
    fun `moving channel 15 to number 1 shifts channels 1 to 14 down by one`() {
        val lineup = Lineup.build(playlistOf(20)).assignNumber(key(15), 1)

        val numbers = lineup.numbers()
        assertEquals(1, numbers[key(15)])
        (1..14).forEach { assertEquals("channel $it", it + 1, numbers[key(it)]) }
        (16..20).forEach { assertEquals("channel $it", it, numbers[key(it)]) }
        assertTrue(lineup.customNumbering)
        assertUniqueNumbers(lineup)
    }

    @Test
    fun `moving channel 1 to number 15 moves channels 2 to 15 up by one`() {
        val lineup = Lineup.build(playlistOf(20)).assignNumber(key(1), 15)

        val numbers = lineup.numbers()
        assertEquals(15, numbers[key(1)])
        (2..15).forEach { assertEquals("channel $it", it - 1, numbers[key(it)]) }
        (16..20).forEach { assertEquals("channel $it", it, numbers[key(it)]) }
        assertUniqueNumbers(lineup)
    }

    @Test
    fun `a free number is taken without moving any other channel`() {
        val lineup = Lineup.build(playlistOf(5)).assignNumber(key(3), 50)

        assertEquals(listOf(key(1) to 1, key(2) to 2, key(4) to 4, key(5) to 5, key(3) to 50), lineup.listed())
    }

    @Test
    fun `shifting stops at the first free number`() {
        val start = Lineup.build(playlist(listOf(1, 2, 3, 10, 11, 12).mapIndexed { i, chno -> channel(i + 1, chno = chno) }))

        val lineup = start.assignNumber(key(6), 2)

        assertEquals(
            listOf(key(1) to 1, key(6) to 2, key(2) to 3, key(3) to 4, key(4) to 10, key(5) to 11),
            lineup.listed(),
        )
    }

    @Test
    fun `assigning a channel its own number keeps every number`() {
        val start = Lineup.build(playlistOf(4))

        assertEquals(start.listed(), start.assignNumber(key(2), 2).listed())
    }

    @Test
    fun `numbers outside 1 to 99999 are rejected`() {
        val lineup = Lineup.build(playlistOf(2))

        assertThrows(IllegalArgumentException::class.java) { lineup.assignNumber(key(1), 0) }
        assertThrows(IllegalArgumentException::class.java) { lineup.assignNumber(key(1), Lineup.MAX_NUMBER + 1) }
    }

    @Test
    fun `numbers stay unique through any sequence of moves`() {
        val random = Random(42)
        var lineup = Lineup.build(playlistOf(30))
        repeat(500) {
            val a = key(random.nextInt(1, 31))
            lineup = if (random.nextBoolean()) {
                lineup.assignNumber(a, random.nextInt(1, 45))
            } else {
                lineup.swapNumbers(a, key(random.nextInt(1, 31)))
            }
            assertUniqueNumbers(lineup)
        }
        assertEquals(30, lineup.view(Category.All).size)
    }

    // --- Reordering ---

    @Test
    fun `moving a channel up swaps its number with the channel above it in the list`() {
        val lineup = Lineup.build(playlistOf(4)).moveInList(Category.All, key(3), -1)

        assertEquals(listOf(key(1) to 1, key(3) to 2, key(2) to 3, key(4) to 4), lineup.listed())
        assertTrue(lineup.customNumbering)
    }

    @Test
    fun `moving down from the last place of a list changes nothing`() {
        val start = Lineup.build(playlistOf(3))

        assertSame(start, start.moveInList(Category.All, key(3), +1))
        assertSame(start, start.moveInList(Category.All, key(1), -1))
    }

    @Test
    fun `moving within a group swaps with the neighbour in that group only`() {
        val start = Lineup.build(
            playlist(listOf(channel(1, group = "News"), channel(2, group = "Sport"), channel(3, group = "News"))),
        )

        val lineup = start.moveInList(Category.Group("News"), key(3), -1)

        assertEquals(listOf(key(3) to 1, key(1) to 3), lineup.listed(Category.Group("News")))
        assertEquals(2, lineup.numbers()[key(2)])
    }

    // --- Favorites and hidden channels ---

    @Test
    fun `favorites list holds favorite channels in number order`() {
        val lineup = Lineup.build(playlistOf(5))
            .toggleFavorite(key(4))
            .toggleFavorite(key(2))

        assertEquals(listOf(key(2), key(4)), lineup.listed(Category.Favorites).map { it.first })
        assertTrue(lineup.isFavorite(lineup.playlist.indexOfKey(key(4))))
    }

    @Test
    fun `toggling a favorite twice removes it`() {
        val lineup = Lineup.build(playlistOf(3)).toggleFavorite(key(1)).toggleFavorite(key(1))

        assertEquals(0, lineup.view(Category.Favorites).size)
    }

    @Test
    fun `hidden channels leave every list but the hidden list and keep their number`() {
        val lineup = Lineup.build(playlistOf(4)).toggleFavorite(key(2)).setHidden(key(2), true)

        assertEquals(listOf(key(1), key(3), key(4)), lineup.listed().map { it.first })
        assertEquals(0, lineup.view(Category.Favorites).size)
        assertEquals(0, lineup.view(Category.Group("G")).keysOrNull().count { it == key(2) })
        assertEquals(listOf(key(2) to 2), lineup.listed(Category.Hidden))
    }

    @Test
    fun `showing a hidden channel puts it back at its number, still a favorite`() {
        val lineup = Lineup.build(playlistOf(4)).toggleFavorite(key(2)).setHidden(key(2), true).setHidden(key(2), false)

        assertEquals(listOf(key(1) to 1, key(2) to 2, key(3) to 3, key(4) to 4), lineup.listed())
        assertEquals(listOf(key(2)), lineup.listed(Category.Favorites).map { it.first })
    }

    @Test
    fun `categories list groups in playlist order with counts of visible channels`() {
        val lineup = Lineup.build(
            playlist(
                listOf(
                    channel(1, group = "Sport"),
                    channel(2, group = "News"),
                    channel(3, group = "Sport"),
                    channel(4, group = null),
                ),
            ),
        ).toggleFavorite(key(1)).setHidden(key(3), true)

        assertEquals(
            listOf(
                CategoryCount(Category.All, 3),
                CategoryCount(Category.Favorites, 1),
                CategoryCount(Category.Group("Sport"), 1),
                CategoryCount(Category.Group("News"), 1),
                CategoryCount(Category.Hidden, 1),
            ),
            lineup.categories(),
        )
    }

    // --- Channel up/down ---

    @Test
    fun `channel up and down follow custom numbers, skip hidden channels and wrap`() {
        val lineup = Lineup.build(playlistOf(4)).assignNumber(key(4), 1).setHidden(key(2), true)
        val all = lineup.view(Category.All)

        assertEquals(listOf(key(4), key(1), key(3)), all.keysOrNull())
        assertEquals(key(1), all.keyAt(all.step(key(4), +1)))
        assertEquals(key(4), all.keyAt(all.step(key(3), +1)))
        assertEquals(key(3), all.keyAt(all.step(key(4), -1)))
    }

    @Test
    fun `stepping from a channel outside the list goes to its nearest neighbour by number`() {
        val lineup = Lineup.build(playlistOf(6)).toggleFavorite(key(2)).toggleFavorite(key(5))
        val favorites = lineup.view(Category.Favorites)

        assertEquals(key(5), favorites.keyAt(favorites.step(key(3), +1)))
        assertEquals(key(2), favorites.keyAt(favorites.step(key(3), -1)))
        assertEquals(key(2), favorites.keyAt(favorites.step(key(6), +1)))
        assertEquals(key(2), favorites.keyAt(favorites.step(null, +1)))
        assertEquals(-1, lineup.view(Category.Hidden).step(key(1), +1))
    }

    // --- Playlist refresh ---

    @Test
    fun `without custom numbers a refresh follows the new playlist order`() {
        val before = Lineup.build(playlistOf(3))

        val after = Lineup.build(playlist(listOf(channel(3), channel(9), channel(1))), before.toPrefs())

        assertEquals(listOf(key(3) to 1, key(9) to 2, key(1) to 3), after.listed())
    }

    @Test
    fun `custom numbers survive a refresh and new channels go after the highest number`() {
        val before = Lineup.build(playlistOf(3)).assignNumber(key(3), 1)

        val after = Lineup.build(playlist(listOf(channel(7), channel(1), channel(2), channel(3))), before.toPrefs())

        assertEquals(listOf(key(3) to 1, key(1) to 2, key(2) to 3, key(7) to 4), after.listed())
    }

    @Test
    fun `a channel missing from a refresh keeps its number reserved and gets it back when it returns`() {
        val custom = Lineup.build(playlistOf(4)).swapNumbers(key(1), key(2))

        val without3 = Lineup.build(playlist(listOf(channel(1), channel(2), channel(4), channel(5))), custom.toPrefs())
        assertEquals(listOf(key(2) to 1, key(1) to 2, key(4) to 4, key(5) to 5), without3.listed())

        val back = Lineup.build(playlist(listOf(channel(1), channel(2), channel(3), channel(4), channel(5))), without3.toPrefs())
        assertEquals(listOf(key(2) to 1, key(1) to 2, key(3) to 3, key(4) to 4, key(5) to 5), back.listed())
    }

    @Test
    fun `a reserved number given to another channel sends the returning channel to the end`() {
        val custom = Lineup.build(playlistOf(3)).swapNumbers(key(1), key(2))
        val without3 = Lineup.build(playlist(listOf(channel(1), channel(2))), custom.toPrefs())
            .assignNumber(key(1), 3)

        val back = Lineup.build(playlistOf(3), without3.toPrefs())

        assertEquals(listOf(key(2) to 1, key(1) to 3, key(3) to 4), back.listed())
        assertUniqueNumbers(back)
    }

    @Test
    fun `duplicate saved numbers keep the first channel in playlist order and move the rest to the end`() {
        val prefs = LineupPrefs(numbers = mapOf(key(1) to 5, key(2) to 5, key(3) to 1))

        val lineup = Lineup.build(playlistOf(3), prefs)

        assertEquals(listOf(key(3) to 1, key(1) to 5, key(2) to 6), lineup.listed())
        assertUniqueNumbers(lineup)
    }

    @Test
    fun `invalid saved numbers are treated as new channels`() {
        val prefs = LineupPrefs(numbers = mapOf(key(1) to 0, key(2) to 2))

        assertEquals(listOf(key(2) to 2, key(1) to 3), Lineup.build(playlistOf(2), prefs).listed())
    }

    @Test
    fun `favorites and hidden channels survive a refresh, also while a channel is missing`() {
        val before = Lineup.build(playlistOf(3)).toggleFavorite(key(1)).setHidden(key(3), true)

        val without1 = Lineup.build(playlist(listOf(channel(2), channel(3))), before.toPrefs())
        assertEquals(0, without1.view(Category.Favorites).size)
        assertEquals(listOf(key(3)), without1.listed(Category.Hidden).map { it.first })

        val back = Lineup.build(playlistOf(3), without1.toPrefs())
        assertEquals(listOf(key(1)), back.listed(Category.Favorites).map { it.first })
        assertEquals(listOf(key(3)), back.listed(Category.Hidden).map { it.first })
    }

    @Test
    fun `reset numbering returns to playlist numbers and keeps favorites and hidden channels`() {
        val lineup = Lineup.build(playlistOf(3))
            .assignNumber(key(3), 1)
            .toggleFavorite(key(2))
            .setHidden(key(1), true)
            .resetNumbering()

        assertFalse(lineup.customNumbering)
        assertEquals(listOf(key(1) to 1), lineup.listed(Category.Hidden))
        assertEquals(listOf(key(2) to 2, key(3) to 3), lineup.listed())
        assertEquals(listOf(key(2)), lineup.listed(Category.Favorites).map { it.first })
    }

    @Test
    fun `rebuilding from saved preferences reproduces the lineup`() {
        val lineup = Lineup.build(playlistOf(6))
            .assignNumber(key(6), 2)
            .swapNumbers(key(1), key(4))
            .toggleFavorite(key(5))
            .setHidden(key(2), true)

        val rebuilt = Lineup.build(lineup.playlist, lineup.toPrefs())

        assertEquals(lineup.listed(), rebuilt.listed())
        assertEquals(lineup.listed(Category.Favorites), rebuilt.listed(Category.Favorites))
        assertEquals(lineup.listed(Category.Hidden), rebuilt.listed(Category.Hidden))
    }

    @Test
    fun `edits of unknown channels change nothing`() {
        val lineup = Lineup.build(playlistOf(2))

        assertSame(lineup, lineup.toggleFavorite("id:missing"))
        assertSame(lineup, lineup.setHidden("id:missing", true))
        assertSame(lineup, lineup.assignNumber("id:missing", 1))
        assertSame(lineup, lineup.swapNumbers(key(1), "id:missing"))
    }

    private fun ChannelView.keysOrNull(): List<String> = (0 until size).map { keyAt(it) }
}
