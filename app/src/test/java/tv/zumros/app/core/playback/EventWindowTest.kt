package tv.zumros.app.core.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class EventWindowTest {

    @Test
    fun `counts only the events of the last window`() {
        val window = EventWindow(windowMs = 60_000)

        assertEquals(1, window.add(0))
        assertEquals(2, window.add(30_000))
        assertEquals(3, window.add(59_999))
        // The event at 0 is a full window old at 60 000.
        assertEquals(3, window.add(60_000))
        assertEquals(2, window.count(100_000))
        assertEquals(0, window.count(200_000))
    }

    @Test
    fun `clear forgets every event`() {
        val window = EventWindow(windowMs = 60_000)
        window.add(0)
        window.add(1)

        window.clear()

        assertEquals(1, window.add(2))
    }
}
