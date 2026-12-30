package tv.zumros.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {

    @Test
    fun `the ZUMROS brand keeps its rose gold and plum`() {
        assertEquals(Color(0xFF170F19), RosePalette.background)
        assertEquals(Color(0xFFE9B1A8), RosePalette.accent)
        assertEquals(Color(0xFFF6CDD0), RosePalette.accentSoft)
        assertEquals(RosePalette.background, RosePalette.onAccent)
        assertEquals(RosePalette.accent.copy(alpha = RosePalette.outline.alpha), RosePalette.outline)
    }

    @Test
    fun `text stays readable on every surface of both identities`() {
        for ((name, colors) in mapOf("rose" to RosePalette, "watch" to WatchPalette)) with(colors) {
            // A white frame behind a floating panel is the worst the picture can do to it.
            val panelOverWhite = panel.compositeOver(Color.White)
            val surfaces = listOf(background, surface, surfaceRaised, surfaceFocused, card, dialog, panelOverWhite)
            for (surface in surfaces) {
                for (text in listOf(textPrimary, textSecondary, accent, accentSoft)) {
                    assertTrue("$name: $text on $surface is ${contrast(text, surface)}", contrast(text, surface) >= READABLE)
                }
            }
            assertTrue("$name: a tile's letter", contrast(accentSoft, tile) >= READABLE)
            assertTrue("$name: a focused primary button", contrast(onAccent, accent) >= READABLE)
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private companion object {
        /** WCAG AA for text of any size. */
        const val READABLE = 4.5f
    }
}
