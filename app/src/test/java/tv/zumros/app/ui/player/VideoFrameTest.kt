package tv.zumros.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.zumros.app.data.settings.AspectMode

class VideoFrameTest {

    private val wide = 16f / 9f

    @Test
    fun `fit shows a narrower picture whole, with bars beside it`() {
        assertEquals(FrameSize(1440, 1080), videoFrame(1920, 1080, 4f / 3f, AspectMode.FIT))
    }

    @Test
    fun `fit shows a wider picture whole, with bars above and below`() {
        assertEquals(FrameSize(1920, 800), videoFrame(1920, 1080, 2.4f, AspectMode.FIT))
    }

    @Test
    fun `fill covers the screen with a narrower picture, which runs past the top and bottom`() {
        assertEquals(FrameSize(1920, 1440), videoFrame(1920, 1080, 4f / 3f, AspectMode.FILL))
    }

    @Test
    fun `fill covers the screen with a wider picture, which runs past the sides`() {
        assertEquals(FrameSize(2592, 1080), videoFrame(1920, 1080, 2.4f, AspectMode.FILL))
    }

    @Test
    fun `stretch is the screen's size whatever the picture's shape`() {
        assertEquals(FrameSize(1920, 1080), videoFrame(1920, 1080, 4f / 3f, AspectMode.STRETCH))
        assertEquals(FrameSize(1920, 1080), videoFrame(1920, 1080, 2.4f, AspectMode.STRETCH))
    }

    @Test
    fun `a picture shaped like the screen fills it exactly in every mode`() {
        for (mode in AspectMode.entries) {
            assertEquals(mode.name, FrameSize(1920, 1080), videoFrame(1920, 1080, wide, mode))
        }
    }

    @Test
    fun `a picture whose shape is not known yet gets the whole screen`() {
        for (mode in AspectMode.entries) {
            assertEquals(mode.name, FrameSize(1920, 1080), videoFrame(1920, 1080, null, mode))
            assertEquals(mode.name, FrameSize(1920, 1080), videoFrame(1920, 1080, 0f, mode))
            assertEquals(mode.name, FrameSize(1920, 1080), videoFrame(1920, 1080, Float.NaN, mode))
        }
    }

    @Test
    fun `an upright phone's video box letterboxes too`() {
        assertEquals(FrameSize(720, 405), videoFrame(720, 405, wide, AspectMode.FIT))
        assertEquals(FrameSize(540, 405), videoFrame(720, 405, 4f / 3f, AspectMode.FIT))
    }

    @Test
    fun `a screen with no size yet is left alone`() {
        assertEquals(FrameSize(0, 0), videoFrame(0, 0, wide, AspectMode.FILL))
    }
}
