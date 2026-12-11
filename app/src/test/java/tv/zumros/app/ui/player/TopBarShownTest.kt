package tv.zumros.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopBarShownTest {

    @Test
    fun `the logo and the clock come with the banner`() {
        assertTrue(topBarShown(compact = false, bannerShown = true, always = false, pictureClear = true))
    }

    @Test
    fun `nothing stays over the picture once the banner has gone`() {
        assertFalse(topBarShown(compact = false, bannerShown = false, always = false, pictureClear = true))
    }

    @Test
    fun `a viewer who chose so keeps them while the picture plays with nothing over it`() {
        assertTrue(topBarShown(compact = false, bannerShown = false, always = true, pictureClear = true))
    }

    @Test
    fun `kept or not, they step aside for a panel or an error over the picture`() {
        assertFalse(topBarShown(compact = false, bannerShown = false, always = true, pictureClear = false))
    }

    @Test
    fun `an upright phone never shows them`() {
        assertFalse(topBarShown(compact = true, bannerShown = true, always = true, pictureClear = true))
    }
}
