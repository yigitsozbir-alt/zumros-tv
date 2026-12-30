package tv.zumros.app.core.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageTextTest {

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

    @Test
    fun `spoken words become a message, with the capital a sentence starts with`() {
        assertEquals("İyi misin", spokenInto("", "iyi misin"))
        assertEquals("Işıkları kapat", spokenInto("", " ışıkları  kapat "))
        assertEquals("Selam nasılsın", spokenInto("Selam", "nasılsın"))
        assertEquals("Gol! Çok iyi", spokenInto("Gol! ", "çok iyi"))
        assertEquals("Selam ", spokenInto("Selam ", "  "))
        assertEquals("", spokenInto("", ""))
    }

    @Test
    fun `a message said at length ends after a whole word where the server would refuse it`() {
        val said = spokenInto("", "kelime ".repeat(100))
        assertTrue(said.length <= MESSAGE_MAX)
        assertTrue(said, said.endsWith(" kelime"))
        assertEquals(MESSAGE_MAX, spokenInto("", "a".repeat(499) + " b").let { it.length + 1 })
        assertEquals("a word that ends exactly there stays", MESSAGE_MAX, spokenInto("", "a".repeat(500) + " b").length)
        assertEquals("one endless word is cut", MESSAGE_MAX, spokenInto("", "a".repeat(900)).length)
        assertEquals("and never through a sign of two halves", MESSAGE_MAX - 1, spokenInto("", "a" + "😀".repeat(400)).length)
        val full = "x".repeat(MESSAGE_MAX)
        assertEquals("nothing typed is lost to what is said", full, spokenInto(full, "daha"))
    }
}
