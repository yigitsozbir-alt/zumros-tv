package tv.zumros.app.ui.channels

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {
    @Test
    fun `a key types its letter in lower case`() {
        assertEquals("a", searchText("A"))
        assertEquals("ş", searchText("Ş"))
        assertEquals("7", searchText("7"))
    }

    @Test
    fun `the two Turkish i letters keep their own lower case`() {
        assertEquals("ı", searchText("I"))
        assertEquals("i", searchText("İ"))
    }
}
