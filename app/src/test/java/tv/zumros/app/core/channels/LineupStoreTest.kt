package tv.zumros.app.core.channels

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import java.io.File

class LineupStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val prefs = LineupPrefs(
        numbers = mapOf("id:a" to 3, "url:https://live.example.com/b.m3u8" to 1, "id:tab\there" to 2),
        favorites = setOf("id:a"),
        hidden = setOf("url:https://live.example.com/b.m3u8", "id:gone"),
    )

    @Test
    fun `saved preferences load back unchanged`() {
        val store = LineupStore(folder.newFolder())

        store.save(SOURCE, prefs)

        assertEquals(prefs, store.load(SOURCE))
    }

    @Test
    fun `each source keeps its own preferences`() {
        val store = LineupStore(folder.newFolder())
        store.save(SOURCE, prefs)

        assertEquals(LineupPrefs(), store.load("m3u:https://other.example.com/list.m3u"))
    }

    @Test
    fun `nothing saved yet loads empty preferences`() {
        assertEquals(LineupPrefs(), LineupStore(File(folder.root, "missing")).load(SOURCE))
    }

    @Test
    fun `malformed lines are skipped and an unknown format is ignored`() {
        val dir = folder.newFolder()
        val store = LineupStore(dir)
        store.save(SOURCE, LineupPrefs(favorites = setOf("id:x")))
        val file = dir.listFiles()!!.single()

        file.writeText("ZUMROS-LINEUP 1\nN\tnot-a-number\tid:a\nN\t4\nF\tid:x\nQ\tid:y\n\nH\tid:z\n")
        assertEquals(LineupPrefs(favorites = setOf("id:x"), hidden = setOf("id:z")), store.load(SOURCE))

        file.writeText("SOMETHING-ELSE 9\nF\tid:x\n")
        assertEquals(LineupPrefs(), store.load(SOURCE))
    }

    @Test
    fun `backups load back in order, with keys and addresses that contain separators`() {
        val store = LineupStore(folder.newFolder())
        val backups = LineupPrefs(
            backups = mapOf(
                "id:a" to listOf(
                    StreamBackup.Entry("url:https://live.example.com/b.m3u8?x=1\tz"),
                    StreamBackup.Address("https://backup.example.com/a%20b.m3u8?token=1&n=2"),
                ),
                "id:tab\there" to listOf(StreamBackup.Entry("id:a")),
            ),
        )

        store.save(SOURCE, backups)

        assertEquals(backups, store.load(SOURCE))
    }

    @Test
    fun `invalid backup lines are skipped and each channel keeps at most the limit`() {
        val dir = folder.newFolder()
        val store = LineupStore(dir)
        store.save(SOURCE, LineupPrefs())
        val file = dir.listFiles()!!.single()
        val lines = (1..StreamBackup.MAX_PER_CHANNEL + 2).map { "B\tA\thttps%3A%2F%2Fb$it.example.com%2Fl.m3u8\tid:a" }

        file.writeText(
            "ZUMROS-LINEUP 1\nB\tA\tnot-an-address\tid:a\nB\tE\tid%3Aa\tid:a\nB\tQ\tx\tid:a\nB\tE\t\tid:a\n" +
                lines.joinToString("\n") + "\n",
        )

        val loaded = store.load(SOURCE).backups.getValue("id:a")
        assertEquals((1..StreamBackup.MAX_PER_CHANNEL).map { StreamBackup.Address("https://b$it.example.com/l.m3u8") }, loaded)
    }

    @Test
    fun `file names do not reveal the source address`() {
        val dir = folder.newFolder()
        LineupStore(dir).save(SOURCE, prefs)

        val name = dir.listFiles()!!.single().name
        assertFalse(name.contains("example"))
        assertTrue(name.endsWith(".tsv"))
    }

    @Test
    fun `edits are saved once after the delay, with the latest lineup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingStore(folder.newFolder())
        val repository = LineupRepository(store, TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)
        val first = Lineup.build(PLAYLIST)
        val second = first.toggleFavorite("id:a")

        repository.scheduleSave(SOURCE, first)
        advanceTimeBy(500)
        repository.scheduleSave(SOURCE, second)
        advanceTimeBy(999)
        runCurrent()
        assertEquals(0, store.saves)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, store.saves)
        assertEquals(setOf("id:a"), store.load(SOURCE).favorites)
    }

    @Test
    fun `save now writes at once and cancels a pending save`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingStore(folder.newFolder())
        val repository = LineupRepository(store, TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)
        val lineup = Lineup.build(PLAYLIST).toggleFavorite("id:a")

        repository.scheduleSave(SOURCE, lineup)
        repository.saveNow(SOURCE, lineup)
        runCurrent()
        assertEquals(1, store.saves)

        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, store.saves)
        assertEquals(setOf("id:a"), repository.load(SOURCE).favorites)
    }

    @Test
    fun `a pending save of another source is written when the source changes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = LineupRepository(LineupStore(folder.newFolder()), TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)
        val old = Lineup.build(PLAYLIST).toggleFavorite("id:a")
        val new = Lineup.build(PLAYLIST).setHidden("id:a", true)

        repository.scheduleSave(SOURCE, old)
        repository.scheduleSave(OTHER_SOURCE, new)
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(setOf("id:a"), repository.load(SOURCE).favorites)
        assertEquals(setOf("id:a"), repository.load(OTHER_SOURCE).hidden)
    }

    @Test
    fun `save now keeps a pending save of another source`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = LineupRepository(LineupStore(folder.newFolder()), TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)

        repository.scheduleSave(SOURCE, Lineup.build(PLAYLIST).toggleFavorite("id:a"))
        repository.saveNow(OTHER_SOURCE, Lineup.build(PLAYLIST).setHidden("id:a", true))
        runCurrent()

        assertEquals(setOf("id:a"), repository.load(SOURCE).favorites)
        assertEquals(setOf("id:a"), repository.load(OTHER_SOURCE).hidden)
    }

    @Test
    fun `flush writes a pending save at once, and only once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CountingStore(folder.newFolder())
        val repository = LineupRepository(store, TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)

        repository.scheduleSave(SOURCE, Lineup.build(PLAYLIST).toggleFavorite("id:a"))
        repository.flush()
        runCurrent()
        assertEquals(1, store.saves)
        assertEquals(setOf("id:a"), repository.load(SOURCE).favorites)

        advanceTimeBy(5_000)
        runCurrent()
        repository.flush()
        runCurrent()
        assertEquals(1, store.saves)
    }

    @Test
    fun `a source with no lineup yet adopts the one kept under its earlier id, without touching it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val legacy = LineupStore(folder.newFolder())
        legacy.save(OTHER_SOURCE, prefs)
        val repository = LineupRepository(LineupStore(folder.newFolder()), TestScope(dispatcher), dispatcher, legacy = legacy)

        assertEquals(prefs, repository.load(SOURCE, legacyId = OTHER_SOURCE))
        assertEquals(prefs, legacy.load(OTHER_SOURCE))

        repository.saveNow(SOURCE, Lineup.build(PLAYLIST))
        runCurrent()
        assertEquals(LineupPrefs(), repository.load(SOURCE, legacyId = OTHER_SOURCE))
    }

    @Test
    fun `delete all removes every lineup and drops a pending save`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = folder.newFolder()
        val store = CountingStore(dir)
        val repository = LineupRepository(store, TestScope(dispatcher), dispatcher, saveDelayMs = 1_000)
        repository.saveNow(OTHER_SOURCE, Lineup.build(PLAYLIST).toggleFavorite("id:a"))
        runCurrent()
        repository.scheduleSave(SOURCE, Lineup.build(PLAYLIST).toggleFavorite("id:a"))

        repository.deleteAll()
        advanceTimeBy(5_000)
        runCurrent()
        repository.flush()
        runCurrent()

        assertEquals(0, dir.listFiles()!!.size)
        assertEquals(LineupPrefs(), repository.load(SOURCE))
        assertEquals(LineupPrefs(), repository.load(OTHER_SOURCE))
    }

    private class CountingStore(dir: File) : LineupStore(dir) {
        var saves = 0

        override fun save(sourceId: String, prefs: LineupPrefs) {
            saves++
            super.save(sourceId, prefs)
        }
    }

    private companion object {
        const val SOURCE = "m3u:https://lists.example.com/list.m3u"
        const val OTHER_SOURCE = "m3u:https://lists.example.com/other.m3u"

        val PLAYLIST = Playlist(
            channels = listOf(
                Channel(
                    key = "id:a",
                    number = 1,
                    name = "A",
                    group = null,
                    logoUrl = null,
                    streamUrl = "https://live.example.com/a.m3u8",
                    tvgId = "a",
                    tvgName = null,
                    userAgent = null,
                    referrer = null,
                    drmProtected = false,
                ),
            ),
            epgUrls = emptyList(),
            skippedEntries = 0,
            truncated = false,
        )
    }
}
