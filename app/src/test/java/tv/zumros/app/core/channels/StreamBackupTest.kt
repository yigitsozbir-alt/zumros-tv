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

    private val nova1 = channel("url:nova1", "Nova 1", tvgId = "nova1.tr")
    private val nova1Hd = channel("url:nova1-hd", "Nova 1 HD", tvgId = "nova1.tr")
    private val nova1Backup = channel("url:nova1-b", "nova-1 (Backup)")
    private val novaNews = channel("url:novanews", "Nova News", tvgId = "novanews.tr")
    private val other = channel("url:other", "Other")

    private val playlist = Playlist(listOf(nova1, novaNews, nova1Hd, other, nova1Backup), emptyList(), 0, false)

    private fun lineup(prefs: LineupPrefs = LineupPrefs()) = Lineup.build(playlist, prefs)

    private fun address(n: Int) = StreamBackup.Address("https://backup$n.example.com/nova1.m3u8")

    @Test
    fun `entries that share a tvg-id are not linked automatically`() {
        assertEquals(emptyList<StreamBackup>(), lineup().backupsOf(nova1.key))
        assertEquals(emptyList<StreamBackup>(), lineup().backupsOf(nova1Hd.key))
    }

    @Test
    fun `a linked entry is a backup of that channel only`() {
        val linked = lineup().addBackup(nova1.key, StreamBackup.Entry(nova1Hd.key))

        assertEquals(listOf(StreamBackup.Entry(nova1Hd.key)), linked.backupsOf(nova1.key))
        assertEquals(emptyList<StreamBackup>(), linked.backupsOf(nova1Hd.key))
        assertEquals(emptyList<StreamBackup>(), linked.backupsOf(novaNews.key))
    }

    @Test
    fun `backups keep the order they were added in and can be removed`() {
        val linked = lineup()
            .addBackup(nova1.key, address(1))
            .addBackup(nova1.key, StreamBackup.Entry(nova1Hd.key))
            .addBackup(nova1.key, address(2))

        assertEquals(listOf(address(1), StreamBackup.Entry(nova1Hd.key), address(2)), linked.backupsOf(nova1.key))
        assertEquals(listOf(address(1), address(2)), linked.removeBackup(nova1.key, StreamBackup.Entry(nova1Hd.key)).backupsOf(nova1.key))
    }

    @Test
    fun `a channel cannot back up itself, twice, beyond the limit or as an unknown entry`() {
        val base = lineup()
        assertSame(base, base.addBackup(nova1.key, StreamBackup.Entry(nova1.key)))
        assertSame(base, base.addBackup(nova1.key, StreamBackup.Entry("url:missing")))
        assertSame(base, base.addBackup("url:missing", address(1)))

        val once = base.addBackup(nova1.key, address(1))
        assertSame(once, once.addBackup(nova1.key, address(1)))

        var full = base
        for (n in 1..StreamBackup.MAX_PER_CHANNEL) full = full.addBackup(nova1.key, address(n))
        assertEquals(StreamBackup.MAX_PER_CHANNEL, full.backupsOf(nova1.key).size)
        assertSame(full, full.addBackup(nova1.key, address(99)))
    }

    @Test
    fun `backups survive a refresh, edits and a reset of the numbering, also while the channel is missing`() {
        val linked = lineup()
            .addBackup(nova1.key, StreamBackup.Entry(nova1Hd.key))
            .toggleFavorite(nova1.key)
            .assignNumber(nova1.key, 7)

        assertEquals(listOf(StreamBackup.Entry(nova1Hd.key)), linked.resetNumbering().backupsOf(nova1.key))

        val withoutNova1 = Lineup.build(Playlist(listOf(novaNews, nova1Hd), emptyList(), 0, false), linked.toPrefs())
        val back = Lineup.build(playlist, withoutNova1.toPrefs())
        assertEquals(listOf(StreamBackup.Entry(nova1Hd.key)), back.backupsOf(nova1.key))
        assertTrue(back.isFavorite(playlist.indexOfKey(nova1.key)))
        assertEquals(7, back.numberOfKey(nova1.key))
    }

    @Test
    fun `linking a backup changes no number, favorite, hidden state or order`() {
        val base = lineup().toggleFavorite(nova1.key).setHidden(nova1Hd.key, true).assignNumber(nova1.key, 3)

        val linked = base.addBackup(nova1.key, StreamBackup.Entry(nova1Hd.key))

        assertEquals(base.toPrefs().copy(backups = linked.toPrefs().backups), linked.toPrefs())
        val all = linked.view(Category.All)
        val before = base.view(Category.All)
        assertEquals((0 until before.size).map(before::keyAt), (0 until all.size).map(all::keyAt))
    }

    @Test
    fun `suggestions are entries with the same tvg-id or the same name apart from quality words, never other channels`() {
        val suggested = lineup().backupSuggestions(nova1.key).map { playlist.channels[it].key }

        assertEquals(setOf(nova1Hd.key, nova1Backup.key), suggested.toSet())
        assertFalse(novaNews.key in suggested)
        assertFalse(nova1.key in suggested)
    }

    @Test
    fun `linked entries are no longer suggested`() {
        val linked = lineup().addBackup(nova1.key, StreamBackup.Entry(nova1Hd.key))

        assertEquals(listOf(nova1Backup.key), linked.backupSuggestions(nova1.key).map { playlist.channels[it].key })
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
