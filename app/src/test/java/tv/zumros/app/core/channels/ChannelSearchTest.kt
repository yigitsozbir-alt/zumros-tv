package tv.zumros.app.core.channels

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist

class ChannelSearchTest {

    private val names = listOf("Çocuk Kanalı", "Sports HD", "Haber Türk", "HD Sport 2", "Música Clásica", "News 24")

    private val lineup = Lineup.build(
        Playlist(
            channels = names.mapIndexed { i, name ->
                Channel(
                    key = "id:$i",
                    number = i + 1,
                    name = name,
                    group = null,
                    logoUrl = null,
                    streamUrl = "https://live.example.com/$i.m3u8",
                    tvgId = null,
                    tvgName = null,
                    userAgent = null,
                    referrer = null,
                    drmProtected = false,
                )
            },
            epgUrls = emptyList(),
            skippedEntries = 0,
            truncated = false,
        ),
    )

    private val search = ChannelSearch()

    private fun find(query: String, within: Lineup = lineup): List<String> {
        val view = search.find(within, query)
        return (0 until view.size).map { within.playlist.channels[view.indexAt(it)].name }
    }

    @Test
    fun `matches ignore case and accents, including Turkish letters`() {
        assertEquals(listOf("Çocuk Kanalı"), find("cocuk kanali"))
        assertEquals(listOf("Haber Türk"), find("TURK"))
        assertEquals(listOf("Música Clásica"), find("musica clas"))
    }

    @Test
    fun `every word of the query must appear, in any order`() {
        assertEquals(listOf("Sports HD", "HD Sport 2"), find("sport hd"))
    }

    @Test
    fun `a number finds channels whose number starts with it, as well as names containing it`() {
        assertEquals(listOf("Sports HD", "HD Sport 2", "News 24"), find("2"))
    }

    @Test
    fun `results follow channel numbers and leave out hidden channels`() {
        val custom = lineup.assignNumber("id:3", 1).setHidden("id:1", true)

        assertEquals(listOf("HD Sport 2"), find("sport", within = custom))
    }

    @Test
    fun `a blank query finds nothing`() {
        assertEquals(emptyList<String>(), find("   "))
    }

    @Test
    fun `folding is stable for search keys`() {
        assertEquals("cocuk kanali", ChannelSearch.fold("  ÇOCUK   Kanalı "))
        assertEquals("istanbul", ChannelSearch.fold("İSTANBUL"))
    }
}
