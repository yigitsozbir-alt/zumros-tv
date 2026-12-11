package tv.zumros.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class SettingsFormatTest {

    @Test
    fun `a video format is named the way people know it`() {
        assertEquals("H.264", codecLabel("video/avc"))
        assertEquals("H.265", codecLabel("video/hevc"))
        assertEquals("VP9", codecLabel("video/x-vnd.on2.vp9"))
        assertEquals("AV1", codecLabel("video/av01"))
        assertEquals("MPEG-2", codecLabel("video/mpeg2"))
        assertEquals("H.264", codecLabel("VIDEO/AVC"))
    }

    @Test
    fun `an unknown video format keeps its own name without the prefix`() {
        assertEquals("x-future", codecLabel("video/x-future"))
        assertEquals("odd", codecLabel("odd"))
    }

    @Test
    fun `the last update is a date and a 24-hour time in Turkish`() {
        // 2026-12-10T20:05:00Z is 23:05 in Turkey.
        assertEquals("10 Aralık 2026 23:05", updatedText(1_796_933_100_000L))
    }

    @Test
    fun `the last update is in Turkey's time whatever zone the device is set to`() {
        val device = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

            assertEquals("10 Aralık 2026 23:05", updatedText(1_796_933_100_000L))
        } finally {
            TimeZone.setDefault(device)
        }
    }

    @Test
    fun `a refresh rate is a whole number when it is one and keeps two decimals otherwise`() {
        assertEquals("60", refreshRateText(60f))
        assertEquals("50", refreshRateText(50.0001f))
        assertEquals("59,94", refreshRateText(59.94f))
        assertEquals("23,98", refreshRateText(23.976f))
    }

    @Test
    fun `memory is shown in megabytes below a gigabyte and in gigabytes from there`() {
        assertEquals(MemorySize(megabytes = 512, gigabytes = null), memorySize(512))
        assertEquals(MemorySize(megabytes = 1024, gigabytes = "1"), memorySize(1024))
        assertEquals(MemorySize(megabytes = 1900, gigabytes = "1,9"), memorySize(1900))
        assertEquals(MemorySize(megabytes = 3072, gigabytes = "3"), memorySize(3072))
    }
}
