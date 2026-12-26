package tv.zumros.app.ui.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class TypedIntoTest {

    private fun typed(vararg keys: String) = keys.fold("", ::typedInto)

    @Test
    fun `a sentence starts with a capital and goes on in small letters, the Turkish way`() {
        assertEquals("Ilık", typed("I", "L", "I", "K"))
        assertEquals("İyi", typed("İ", "Y", "İ"))
        assertEquals("Gol! Çok iyi", typedInto(typedInto(typedInto("Gol! ", "Ç") + "ok ", "İ") + "y", "İ"))
    }

    @Test
    fun `a full stop inside a word starts no sentence`() {
        assertEquals("Saat 21.a", typedInto("Saat 21.", "A"))
        assertEquals("Bitti mi? E", typedInto("Bitti mi? ", "E"))
    }
}
