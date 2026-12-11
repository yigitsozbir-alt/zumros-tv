package tv.zumros.app.ui.components

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import tv.zumros.app.ui.LocalScreenLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The geometry of a list of equal rows that is moved with the D-pad. Its viewport shows whole
 * rows only, and the focused row stays [rowsAbove] rows from the top while the list moves under
 * it, so no row ever stops half-way at an edge. Without this a TV scrolls the focused row to
 * 30 % of the list's height, wherever that falls between two rows.
 *
 * All sizes are in pixels. [edgePx] is the list's own padding above its first row and below
 * its last, which keeps the focused row's border inside the viewport.
 */
data class RowSlots(val rowPx: Int, val gapPx: Int, val edgePx: Int, val rowsAbove: Int) {
    private val pitchPx: Int get() = rowPx + gapPx

    /** The tallest viewport within [availablePx] that ends exactly under a row. */
    fun wholeRowsHeight(availablePx: Int): Int {
        val rows = rowsIn(availablePx)
        return if (rows == 0) availablePx else 2 * edgePx + rows * rowPx + (rows - 1) * gapPx
    }

    /** The focused row's place, counted in rows from the top: one row stays below it while it can. */
    fun slot(heightPx: Int): Int = min(rowsAbove, max(rowsIn(heightPx) - 2, 0))

    /**
     * How far the list scrolls to put the focused row in its slot. The row is placed by its
     * middle, so the slight growth of a focused row moves nothing. A list at its first or last
     * row cannot scroll that far and simply stays.
     */
    fun scrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val height = containerSize.toInt()
        if (rowsIn(height) == 0) return leastScroll(offset, size, containerSize)
        val slotMiddle = edgePx + slot(height) * pitchPx + rowPx / 2f
        val distance = offset + size / 2f - slotMiddle
        return if (abs(distance) < 1f) 0f else distance
    }

    private fun rowsIn(heightPx: Int): Int = max((heightPx - 2 * edgePx + gapPx) / pitchPx, 0)

    private fun leastScroll(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        return when {
            offset >= 0f && end <= containerSize -> 0f
            offset < 0f && end > containerSize -> 0f
            abs(offset) < abs(end - containerSize) -> offset
            else -> end - containerSize
        }
    }
}

@Composable
fun rememberRowSlots(row: Dp, gap: Dp, edge: Dp, rowsAbove: Int): RowSlots {
    val density = LocalDensity.current
    return remember(density, row, gap, edge, rowsAbove) {
        with(density) { RowSlots(row.roundToPx(), gap.roundToPx(), edge.roundToPx(), rowsAbove) }
    }
}

/**
 * A list moved with the D-pad: [content] gets the modifier that ends its viewport under a whole
 * row, and the list inside keeps its focused row in its slot. A touch screen scrolls with the
 * finger, so there the list keeps all its height and the platform's own behaviour.
 */
@Composable
fun SlottedRows(slots: RowSlots, content: @Composable (Modifier) -> Unit) {
    if (LocalScreenLayout.current.touch) {
        content(Modifier)
        return
    }
    val spec = remember(slots) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                slots.scrollDistance(offset, size, containerSize)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        content(Modifier.wholeRows(slots))
    }
}

/** What is left of the height under the last whole row stays empty. */
private fun Modifier.wholeRows(slots: RowSlots): Modifier = layout { measurable, constraints ->
    val height = if (constraints.hasBoundedHeight) slots.wholeRowsHeight(constraints.maxHeight) else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = min(constraints.minHeight, height), maxHeight = height))
    // A parent that insists on more height gets it as empty room below, not as a list centred in it.
    layout(placeable.width, max(placeable.height, constraints.minHeight)) { placeable.place(0, 0) }
}
