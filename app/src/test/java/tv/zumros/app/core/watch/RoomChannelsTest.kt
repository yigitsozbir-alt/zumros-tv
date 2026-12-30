package tv.zumros.app.core.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import kotlin.random.Random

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
        for (id in listOf("https://example.com/u/p/1", "12345678", "ch.123456789", "WWW.ornek.tr", "10.0.0.1", "a-10.0.0.1")) {
            assertEquals(id, RoomChannel("Örnek"), RoomChannels.of(channel("k", "Örnek", tvgId = id)))
        }
        for (id in listOf("1234567", "Ornek.Spor.tr", "ornek-2.0.1", "ornek+1_hd")) {
            assertEquals(id, RoomChannels.of(channel("k", "Örnek", tvgId = id)).tvgId)
        }
    }

    @Test
    fun aLongNameIsSharedInPartAndFoundByThatPart() {
        val event = "ÖRNEK SPOR 1 | Örnek Kupası Yarı Final 2. Maç: Örnek Takım - Diğer Takım | 26 Aralık 20:45 HD"
        val lineup = lineup(channel("a", "Örnek Spor 1"), channel("b", "  $event "))
        val shared = RoomChannels.of(lineup.playlist.channels[1])
        assertEquals(event.take(80), shared.name)
        assertEquals(1, RoomChannels.find(lineup, shared, playingKey = null))
        assertEquals("before the list is there too", shared, RoomChannels.named(event))
        assertTrue(RoomChannels.sameName(shared, RoomChannels.named(event)))

        // The server refuses half a letter, and a space at the end would not come back.
        assertEquals("a".repeat(79), RoomChannels.named("a".repeat(79) + "\uD83C\uDFAC son").name)
        assertEquals("b".repeat(79), RoomChannels.named("b".repeat(79) + " son").name)
        val whole = "c".repeat(78) + "\uD83C\uDFAC"
        assertEquals(whole, RoomChannels.named("$whole son").name)
    }

    @Test
    fun aNameIsFoundWithoutACopyExactlyWhereItsPlainFormIsTheSame() {
        // Pieces that names are easily told apart by, or wrongly not: capitals, the Turkish i's,
        // letters written with a separate mark, odd spaces, quality marks, and other scripts.
        val pieces = listOf(
            "a", "A", "I", "İ", "ı", "i", "ş", "Ş", "s\u0327", "i\u0307", "I\u0307", "\u0307", "\u0301", "\u212A", "ſ",
            " ", "  ", "\u00A0", "\t", "hd", "HD", " HD", " 4K", " 4\u212A", " fhd ", " sd", "\u0434", "\u0439", "\u0438\u0306", "\u0633", "|",
        )
        val random = Random(7)
        val names = List(3_000) { List(random.nextInt(1, 6)) { pieces.random(random) }.joinToString("") }
        var same = 0
        for (name in names) {
            for (other in listOf(name.uppercase(), name.lowercase(), "$name HD", " $name", name.dropLast(1), names.random(random))) {
                val plain = RoomChannels.plainName(other)
                if (plain.isEmpty()) continue
                val expected = RoomChannels.plainName(name) == plain
                if (expected) same++
                assertEquals("\"$name\" for \"$plain\"", expected, RoomChannels.isNamed(name, plain))
            }
        }
        assertTrue("both answers are met: $same", same in 3_000..16_000)
    }

    private fun lineup(vararg channels: Channel, prefs: LineupPrefs = LineupPrefs()) =
        Lineup.build(Playlist(channels.toList(), epgUrls = emptyList(), skippedEntries = 0, truncated = false), prefs)

    private fun channel(key: String, name: String, tvgId: String? = null) = Channel(
        key = key, number = 0, name = name, group = null, logoUrl = null, streamUrl = "https://example.com/$name", tvgId = tvgId,
        tvgName = null, userAgent = null, referrer = null, drmProtected = false,
    )
}
