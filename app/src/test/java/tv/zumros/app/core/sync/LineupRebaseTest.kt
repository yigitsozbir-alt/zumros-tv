package tv.zumros.app.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.StreamBackup

class LineupRebaseTest {

    private val base = LineupPrefs(
        numbers = mapOf("a" to 1, "b" to 2),
        favorites = setOf("a"),
        hidden = setOf("c"),
        backups = mapOf("a" to listOf(StreamBackup.Entry("b"))),
    )

    @Test
    fun `with no edit since the sync began, the synced prefs are taken as they are`() {
        val synced = base.copy(favorites = setOf("a", "b"))

        assertSame(synced, base.rebase(base = base, onto = synced))
    }

    @Test
    fun `an edit made while a sync ran survives, and so do the changes the sync brought`() {
        // The sync began from base; meanwhile the user hid "a"; the server added "b" to favorites.
        val edited = base.copy(hidden = setOf("a", "c"))
        val synced = base.copy(favorites = setOf("a", "b"))

        val rebased = edited.rebase(base = base, onto = synced)

        assertEquals(setOf("a", "b"), rebased.favorites)
        assertEquals(setOf("a", "c"), rebased.hidden)
    }

    @Test
    fun `an entry the user removed meanwhile stays removed even if the sync still has it`() {
        val edited = base.copy(favorites = emptySet(), hidden = emptySet())
        val synced = base.copy(favorites = setOf("a", "d"))

        val rebased = edited.rebase(base = base, onto = synced)

        assertEquals(setOf("d"), rebased.favorites)
        assertEquals(emptySet<String>(), rebased.hidden)
    }

    @Test
    fun `numbering moves as a whole, as it syncs`() {
        val edited = base.copy(numbers = mapOf("b" to 1, "a" to 2))
        val synced = base.copy(numbers = mapOf("a" to 5, "b" to 6))

        assertEquals(edited.numbers, edited.rebase(base, synced).numbers)
        assertEquals(synced.numbers, base.copy(favorites = emptySet()).rebase(base, synced).numbers)
    }

    @Test
    fun `backups are replayed per channel`() {
        val address = requireNotNull(StreamBackup.address("https://backup.example.com/a.m3u8"))
        val edited = base.copy(backups = mapOf("a" to listOf(StreamBackup.Entry("b"), address)))
        val synced = base.copy(backups = mapOf("a" to listOf(StreamBackup.Entry("b")), "d" to listOf(StreamBackup.Entry("e"))))

        val rebased = edited.rebase(base, synced)

        assertEquals(listOf(StreamBackup.Entry("b"), address), rebased.backups["a"])
        assertEquals(listOf(StreamBackup.Entry("e")), rebased.backups["d"])

        val cleared = base.copy(backups = emptyMap()).rebase(base, synced)
        assertEquals(setOf("d"), cleared.backups.keys)
    }
}
