package tv.zumros.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelMonogramTest {

    @Test
    fun `the tile shows the name's first letter or digit, upper-cased in Turkish`() {
        assertEquals("N", monogramOf("Nova TV"))
        assertEquals("İ", monogramOf("istanbul Haber"))
        assertEquals("I", monogramOf("ışık FM"))
        assertEquals("9", monogramOf(" (9) Kanal"))
        assertEquals("Ç", monogramOf("çocuk"))
    }

    @Test
    fun `a name without a letter or digit still gets a tile`() {
        assertEquals("·", monogramOf(""))
        assertEquals("·", monogramOf("★ ★"))
    }
}
