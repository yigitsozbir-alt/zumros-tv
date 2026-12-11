package tv.zumros.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RowSlotsTest {
    // The channel list at the TV's density: 64 dp rows, 8 dp apart, 4 dp at each edge.
    private val slots = RowSlots(rowPx = 128, gapPx = 16, edgePx = 8, rowsAbove = 2)

    @Test
    fun `a viewport shrinks to the whole rows it can show`() {
        // 5 rows need 8 + 5 * 128 + 4 * 16 + 8 = 720; the 16 px left over would show a sliver of a sixth.
        assertEquals(720, slots.wholeRowsHeight(736))
        assertEquals(720, slots.wholeRowsHeight(720))
        assertEquals(576, slots.wholeRowsHeight(719))
    }

    @Test
    fun `a viewport too short for one row keeps its height`() {
        assertEquals(100, slots.wholeRowsHeight(100))
    }

    @Test
    fun `the focused row is kept two rows from the top`() {
        val slotTop = 8f + 2 * 144
        assertEquals(0f, slots.scrollDistance(offset = slotTop, size = 128f, containerSize = 720f), 0f)
        // One row further down: the list moves up by exactly one row.
        assertEquals(144f, slots.scrollDistance(offset = slotTop + 144, size = 128f, containerSize = 720f), 0f)
        // At the top of the list it asks to scroll back, which the list cannot do, so nothing moves.
        assertEquals(-288f, slots.scrollDistance(offset = 8f, size = 128f, containerSize = 720f), 0f)
    }

    @Test
    fun `a row that grew with focus does not move the list`() {
        val slotTop = 8f + 2 * 144
        val grown = 128f * 1.02f
        val offset = slotTop - (grown - 128f) / 2
        assertEquals(0f, slots.scrollDistance(offset = offset, size = grown, containerSize = 720f), 0f)
    }

    @Test
    fun `a shorter viewport keeps one row below the focused one while it can`() {
        // Four rows fit: the focused row still has two above and one below.
        assertEquals(2, slots.slot(8 + 4 * 128 + 3 * 16 + 8))
        // Three rows: one above, one below.
        assertEquals(1, slots.slot(8 + 3 * 128 + 2 * 16 + 8))
        // Two rows or one: the focused row is the first.
        assertEquals(0, slots.slot(8 + 2 * 128 + 16 + 8))
        assertEquals(0, slots.slot(8 + 128 + 8))
    }

    @Test
    fun `a viewport without room for a row only brings the focused row into view`() {
        // Already inside: nothing to do.
        assertEquals(0f, slots.scrollDistance(offset = 10f, size = 60f, containerSize = 100f), 0f)
        // Below the bottom edge: the least scroll that shows it.
        assertEquals(40f, slots.scrollDistance(offset = 80f, size = 60f, containerSize = 100f), 0f)
        // Above the top edge.
        assertEquals(-20f, slots.scrollDistance(offset = -20f, size = 60f, containerSize = 100f), 0f)
    }
}
