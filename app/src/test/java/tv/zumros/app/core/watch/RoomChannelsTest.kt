package tv.zumros.app.core.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist

class RoomChannelsTest {

    @Test
    fun theGuideIdFindsAChannelWhateverItIsCalledHere() {
        val lineup = lineup(channel("a", "Örnek Haber"), channel("b", "Kanal B", tvgId = "Ornek.Spor.tr"))
        assertEquals(1, RoomChannels.find(lineup, RoomChannel("Örnek Spor", "Ornek.Spor.tr"), playingKey = null))
    }

    @Test
    fun anUnknownGuideIdFallsBackToTheName() {
        val lineup = lineup(channel("a", "Örnek Haber", tvgId = "a.tr"), channel("b", "ÖRNEK  SPOR HD"))
        assertEquals(1, RoomChannels.find(lineup, RoomChannel("Örnek Spor", "other.tr"), playingKey = null))
    }

    @Test
    fun namesAreEqualWhateverTheirCaseSpacingTurkishIsOrQualityMark() {
        val same = listOf("Işık İl TV", "ışık  il tv", "IŞIK İL TV HD", " IŞIK il tv FHD ")
        assertEquals(1, same.map(RoomChannels::plainName).distinct().size)
        // One mark is dropped, and never the whole name.
        assertEquals("örnek hd", RoomChannels.plainName("Örnek HD 4K"))
        assertEquals("hd", RoomChannels.plainName("HD"))
    }

    @Test
    fun aDifferentChannelIsNeverTakenForTheRooms() {
        val lineup = lineup(channel("a", "Örnek Spor 2"), channel("b", "Örnek"))
        assertEquals(-1, RoomChannels.find(lineup, RoomChannel("Örnek Spor"), playingKey = null))
        assertEquals(-1, RoomChannels.find(lineup, RoomChannel("  "), playingKey = null))
    }

    @Test
    fun ofSeveralTheOnePlayingStaysThenTheViewersSmallestShownNumberWins() {
        val channels = arrayOf(channel("a", "Spor"), channel("b", "Spor HD"), channel("c", "SPOR 4K"))
        val wanted = RoomChannel("spor")
        assertEquals(2, RoomChannels.find(lineup(*channels), wanted, playingKey = "c"))
        assertEquals(0, RoomChannels.find(lineup(*channels), wanted, playingKey = null))
        val renumbered = lineup(*channels, prefs = LineupPrefs(numbers = mapOf("c" to 1)))
        assertEquals(2, RoomChannels.find(renumbered, wanted, playingKey = null))
        val hidden = lineup(*channels, prefs = LineupPrefs(hidden = setOf("a")))
        assertEquals(1, RoomChannels.find(hidden, wanted, playingKey = null))
        val allHidden = lineup(*channels, prefs = LineupPrefs(hidden = setOf("a", "b", "c")))
        assertEquals(0, RoomChannels.find(allHidden, wanted, playingKey = null))
    }

    @Test
    fun aRoomLearnsANameAndAGuideIdOnly() {
        val plain = channel("https://example.com/live/1.m3u8", " Örnek Spor ", tvgId = "Ornek.Spor.tr@HD")
        assertEquals(RoomChannel("Örnek Spor", "Ornek.Spor.tr@HD"), RoomChannels.of(plain))
        // A guide id that is no id is left out: some lists put an address there.
        assertNull(RoomChannels.of(channel("k", "Örnek", tvgId = "https://example.com/u/p/1")).tvgId)
    }

    private fun lineup(vararg channels: Channel, prefs: LineupPrefs = LineupPrefs()) =
        Lineup.build(Playlist(channels.toList(), epgUrls = emptyList(), skippedEntries = 0, truncated = false), prefs)

    private fun channel(key: String, name: String, tvgId: String? = null) = Channel(
        key = key, number = 0, name = name, group = null, logoUrl = null, streamUrl = "https://example.com/$name", tvgId = tvgId,
        tvgName = null, userAgent = null, referrer = null, drmProtected = false,
    )
}
