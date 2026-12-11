package tv.zumros.app.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusDrawnTest {

    @Test
    fun `a screen driven with the remote always draws focus`() {
        assertTrue(focusDrawn(touchLayout = false, keyboardMode = true))
        assertTrue(focusDrawn(touchLayout = false, keyboardMode = false))
    }

    @Test
    fun `a touch screen draws no focus while it is only touched`() {
        assertFalse(focusDrawn(touchLayout = true, keyboardMode = false))
    }

    @Test
    fun `a touch screen draws focus once keys move it`() {
        assertTrue(focusDrawn(touchLayout = true, keyboardMode = true))
    }
}
