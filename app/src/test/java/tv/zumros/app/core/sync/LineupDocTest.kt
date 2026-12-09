package tv.zumros.app.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject

class LineupDocTest {

    private val keys = listOf("https://example.com/live/a.m3u8?token=SECRET", "tvg:b", "tvg:c", "tvg:d")
    private val resolver = KeyResolver(keys)
    private val a = keys[0]
    private val b = keys[1]
    private val c = keys[2]
    private val d = keys[3]

    @Test
    fun `a device's edits become stamped entries and read back as the same lineup`() {
        val local = LineupPrefs(
            numbers = mapOf(a to 3, b to 1, c to 2),
            favorites = setOf(a),
            hidden = setOf(d),
            backups = mapOf(b to listOf(StreamBackup.Entry(c))),
        )

        val doc = LineupDoc().record(local, resolver, at = 100)

        assertEquals(local, doc.toPrefs(LineupPrefs(), resolver))
        assertEquals(100L, doc.numbering?.at)
        assertEquals(Stamp(true, 100L), doc.favorites[SyncKeys.hash(a)])
    }

    @Test
    fun `channel keys never appear in the synced document, only their hashes`() {
        val doc = LineupDoc().record(LineupPrefs(favorites = setOf(a), numbers = mapOf(a to 1)), resolver, at = 1)

        val text = Json.write(doc.toJson())

        assertFalse(text, text.contains("SECRET"))
        assertFalse(text, text.contains("example.com"))
        assertTrue(text.contains(SyncKeys.hash(a)))
    }

    @Test
    fun `typed backup addresses stay on the device`() {
        val address = StreamBackup.Address("https://example.com/backup?token=SECRET")
        val local = LineupPrefs(backups = mapOf(a to listOf(StreamBackup.Entry(b), address)))

        val doc = LineupDoc().record(local, resolver, at = 5)

        assertFalse(Json.write(doc.toJson()).contains("SECRET"))
        assertEquals(listOf(StreamBackup.Entry(b)), doc.toPrefs(LineupPrefs(), resolver).backups[a])
        assertEquals(listOf(StreamBackup.Entry(b), address), doc.toPrefs(local, resolver).backups[a])
    }

    @Test
    fun `merging is order independent, entry by entry, newest first`() {
        val phone = LineupDoc().record(LineupPrefs(favorites = setOf(a, b)), resolver, at = 10)
        // The TV removed b later, and added c.
        val tv = phone.record(LineupPrefs(favorites = setOf(a, c)), resolver, at = 20)
        val phoneLater = phone.record(LineupPrefs(favorites = setOf(a, b), hidden = setOf(d)), resolver, at = 15)

        val one = phoneLater.merge(tv)
        val other = tv.merge(phoneLater)

        assertEquals(one, other)
        val merged = one.toPrefs(LineupPrefs(), resolver)
        assertEquals(setOf(a, c), merged.favorites)
        assertEquals(setOf(d), merged.hidden)
    }

    @Test
    fun `equal times still merge the same way in both orders`() {
        val on = LineupDoc(favorites = mapOf("h" to Stamp(true, 7)))
        val off = LineupDoc(favorites = mapOf("h" to Stamp(false, 7)))

        assertEquals(on.merge(off), off.merge(on))
        assertEquals(on.merge(on), on)
    }

    @Test
    fun `a local edit wins over the value it replaced even when the device clock is behind`() {
        val synced = LineupDoc(favorites = mapOf(SyncKeys.hash(a) to Stamp(true, 1_000)))

        val edited = synced.record(LineupPrefs(), resolver, at = 400)

        assertEquals(Stamp(false, 1_001L), edited.favorites[SyncKeys.hash(a)])
        assertEquals(edited, edited.merge(synced))
    }

    @Test
    fun `an older stale copy never overwrites a newer edit`() {
        val newer = LineupDoc().record(LineupPrefs(hidden = setOf(b)), resolver, at = 50)
        val stale = LineupDoc().record(LineupPrefs(hidden = emptySet(), favorites = setOf(b)), resolver, at = 40)
            .record(LineupPrefs(hidden = setOf(c), favorites = setOf(b)), resolver, at = 41)

        val merged = stale.merge(newer).toPrefs(LineupPrefs(), resolver)

        assertEquals(setOf(b, c), merged.hidden)
        assertEquals(setOf(b), merged.favorites)
    }

    @Test
    fun `numbering merges as a whole, so numbers stay unique`() {
        val phone = LineupDoc().record(LineupPrefs(numbers = mapOf(a to 1, b to 2)), resolver, at = 10)
        val tv = LineupDoc().record(LineupPrefs(numbers = mapOf(a to 2, b to 1)), resolver, at = 11)

        assertEquals(mapOf(a to 2, b to 1), phone.merge(tv).toPrefs(LineupPrefs(), resolver).numbers)
    }

    @Test
    fun `entries this device cannot resolve are kept and passed on`() {
        val other = LineupDoc(favorites = mapOf(SyncKeys.hash("tvg:elsewhere") to Stamp(true, 3)))

        val recorded = other.record(LineupPrefs(favorites = setOf(a)), resolver, at = 9)

        assertEquals(Stamp(true, 3L), recorded.favorites[SyncKeys.hash("tvg:elsewhere")])
        assertEquals(setOf(a), recorded.toPrefs(LineupPrefs(), resolver).favorites)
    }

    @Test
    fun `nothing to record leaves the document unchanged`() {
        val doc = LineupDoc().record(LineupPrefs(favorites = setOf(a), numbers = mapOf(b to 1)), resolver, at = 3)

        assertEquals(doc, doc.record(doc.toPrefs(LineupPrefs(), resolver), resolver, at = 99))
    }

    @Test
    fun `json round trip, and documents of a newer schema are not read`() {
        val doc = LineupDoc().record(
            LineupPrefs(numbers = mapOf(a to 1), favorites = setOf(b), hidden = setOf(c), backups = mapOf(d to listOf(StreamBackup.Entry(a)))),
            resolver,
            at = 12,
        ).record(LineupPrefs(numbers = mapOf(a to 1), hidden = setOf(c), backups = mapOf(d to listOf(StreamBackup.Entry(a)))), resolver, at = 13)

        val parsed = LineupDoc.fromJson(Json.parse(Json.write(doc.toJson())).asObject()!!)

        assertEquals(doc, parsed)
        assertNull(LineupDoc.fromJson(mapOf("schema" to "2")))
    }

    @Test
    fun `a reset to the playlist's numbering syncs as an empty numbering`() {
        val numbered = LineupDoc().record(LineupPrefs(numbers = mapOf(a to 5)), resolver, at = 1)

        val reset = numbered.record(LineupPrefs(), resolver, at = 2)

        assertEquals(Stamp(emptyMap<String, Int>(), 2L), reset.numbering)
        assertEquals(emptyMap<String, Int>(), reset.merge(numbered).toPrefs(LineupPrefs(), resolver).numbers)
    }
}
