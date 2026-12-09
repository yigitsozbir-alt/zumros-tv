package tv.zumros.app.core.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist

class StreamBackupTest {

    private fun channel(key: String, name: String, tvgId: String? = null, n: Int = 0) = Channel(
        key = key,
        number = n,
        name = name,
        group = null,
        logoUrl = null,
        streamUrl = "https://live.example.com/${key.substringAfter(':')}.m3u8",
        tvgId = tvgId,
        tvgName = null,
        userAgent = null,
        referrer = null,
        drmProtected = false,
    )

    private val trt1 = channel("url:trt1", "TRT 1", tvgId = "trt1.tr")
    private val trt1Hd = channel("url:trt1-hd", "TRT 1 HD", tvgId = "trt1.tr")
    private val trt1Backup = channel("url:trt1-b", "trt-1 (Backup)")
    private val trtHaber = channel("url:trthaber", "TRT Haber", tvgId = "trthaber.tr")
    private val other = channel("url:other", "Other")

    private val playlist = Playlist(listOf(trt1, trtHaber, trt1Hd, other, trt1Backup), emptyList(), 0, false)

    private fun lineup(prefs: LineupPrefs = LineupPrefs()) = Lineup.build(playlist, prefs)

    private fun address(n: Int) = StreamBackup.Address("https://backup$n.example.com/trt1.m3u8")

    @Test
    fun `entries that share a tvg-id are not linked automatically`() {
        assertEquals(emptyList<StreamBackup>(), lineup().backupsOf(trt1.key))
        assertEquals(emptyList<StreamBackup>(), lineup().backupsOf(trt1Hd.key))
    }

    @Test
    fun `a linked entry is a backup of that channel only`() {
        val linked = lineup().addBackup(trt1.key, StreamBackup.Entry(trt1Hd.key))

        assertEquals(listOf(StreamBackup.Entry(trt1Hd.key)), linked.backupsOf(trt1.key))
        assertEquals(emptyList<StreamBackup>(), linked.backupsOf(trt1Hd.key))
        assertEquals(emptyList<StreamBackup>(), linked.backupsOf(trtHaber.key))
    }

    @Test
    fun `backups keep the order they were added in and can be removed`() {
        val linked = lineup()
            .addBackup(trt1.key, address(1))
            .addBackup(trt1.key, StreamBackup.Entry(trt1Hd.key))
            .addBackup(trt1.key, address(2))

        assertEquals(listOf(address(1), StreamBackup.Entry(trt1Hd.key), address(2)), linked.backupsOf(trt1.key))
        assertEquals(listOf(address(1), address(2)), linked.removeBackup(trt1.key, StreamBackup.Entry(trt1Hd.key)).backupsOf(trt1.key))
    }

    @Test
    fun `a channel cannot back up itself, twice, beyond the limit or as an unknown entry`() {
        val base = lineup()
        assertSame(base, base.addBackup(trt1.key, StreamBackup.Entry(trt1.key)))
        assertSame(base, base.addBackup(trt1.key, StreamBackup.Entry("url:missing")))
        assertSame(base, base.addBackup("url:missing", address(1)))

        val once = base.addBackup(trt1.key, address(1))
        assertSame(once, once.addBackup(trt1.key, address(1)))

        var full = base
        for (n in 1..StreamBackup.MAX_PER_CHANNEL) full = full.addBackup(trt1.key, address(n))
        assertEquals(StreamBackup.MAX_PER_CHANNEL, full.backupsOf(trt1.key).size)
        assertSame(full, full.addBackup(trt1.key, address(99)))
    }

    @Test
    fun `backups survive a refresh, edits and a reset of the numbering, also while the channel is missing`() {
        val linked = lineup()
            .addBackup(trt1.key, StreamBackup.Entry(trt1Hd.key))
            .toggleFavorite(trt1.key)
            .assignNumber(trt1.key, 7)

        assertEquals(listOf(StreamBackup.Entry(trt1Hd.key)), linked.resetNumbering().backupsOf(trt1.key))

        val withoutTrt1 = Lineup.build(Playlist(listOf(trtHaber, trt1Hd), emptyList(), 0, false), linked.toPrefs())
        val back = Lineup.build(playlist, withoutTrt1.toPrefs())
        assertEquals(listOf(StreamBackup.Entry(trt1Hd.key)), back.backupsOf(trt1.key))
        assertTrue(back.isFavorite(playlist.indexOfKey(trt1.key)))
        assertEquals(7, back.numberOfKey(trt1.key))
    }

    @Test
    fun `linking a backup changes no number, favorite, hidden state or order`() {
        val base = lineup().toggleFavorite(trt1.key).setHidden(trt1Hd.key, true).assignNumber(trt1.key, 3)

        val linked = base.addBackup(trt1.key, StreamBackup.Entry(trt1Hd.key))

        assertEquals(base.toPrefs().copy(backups = linked.toPrefs().backups), linked.toPrefs())
        val all = linked.view(Category.All)
        val before = base.view(Category.All)
        assertEquals((0 until before.size).map(before::keyAt), (0 until all.size).map(all::keyAt))
    }

    @Test
    fun `suggestions are entries with the same tvg-id or the same name apart from quality words, never other channels`() {
        val suggested = lineup().backupSuggestions(trt1.key).map { playlist.channels[it].key }

        assertEquals(setOf(trt1Hd.key, trt1Backup.key), suggested.toSet())
        assertFalse(trtHaber.key in suggested)
        assertFalse(trt1.key in suggested)
    }

    @Test
    fun `linked entries are no longer suggested`() {
        val linked = lineup().addBackup(trt1.key, StreamBackup.Entry(trt1Hd.key))

        assertEquals(listOf(trt1Backup.key), linked.backupSuggestions(trt1.key).map { playlist.channels[it].key })
    }

    @Test
    fun `typed addresses must be complete http or https addresses`() {
        assertEquals(StreamBackup.Address("https://backup.example.com/live.m3u8"), StreamBackup.address("  https://backup.example.com/live.m3u8 "))
        assertEquals(StreamBackup.Address("http://backup.example.com:8080/1.ts"), StreamBackup.address("http://backup.example.com:8080/1.ts"))
        assertNull(StreamBackup.address(""))
        assertNull(StreamBackup.address("backup.example.com/live.m3u8"))
        assertNull(StreamBackup.address("ftp://backup.example.com/live.ts"))
        assertNull(StreamBackup.address("https://backup.example.com/a b.m3u8"))
        assertNull(StreamBackup.address("https://backup.example.com/" + "a".repeat(StreamBackup.MAX_ADDRESS_LENGTH)))
    }

    @Test
    fun `a typed address never appears in logs`() {
        assertFalse(address(1).toString().contains("example.com"))
    }
}
