package tv.zumros.app.update

import android.content.ActivityNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenFirstTest {

    private val opened = mutableListOf<String>()

    @Test
    fun `the first screen that opens is the only one opened`() {
        assertTrue(openFirst(listOf("for this app", "all apps")) { opened += it })
        assertEquals(listOf("for this app"), opened)
    }

    @Test
    fun `a screen the device does not have gives way to the next`() {
        val result = openFirst(listOf("for this app", "all apps")) { screen ->
            if (screen == "for this app") throw ActivityNotFoundException()
            opened += screen
        }
        assertTrue(result)
        assertEquals(listOf("all apps"), opened)
    }

    @Test
    fun `a screen this app may not open gives way to the next`() {
        val result = openFirst(listOf("for this app", "all apps")) { screen ->
            if (screen == "for this app") throw SecurityException()
            opened += screen
        }
        assertTrue(result)
        assertEquals(listOf("all apps"), opened)
    }

    @Test
    fun `with none of the screens nothing opens`() {
        assertFalse(openFirst(listOf("for this app", "all apps")) { throw ActivityNotFoundException() })
        assertFalse(openFirst(emptyList<String>()) { opened += it })
        assertTrue(opened.isEmpty())
    }
}
