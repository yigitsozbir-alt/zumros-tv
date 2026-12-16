package tv.zumros.app.ui.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateFormatTest {

    private val megabyte = 1024L * 1024

    @Test
    fun `a size is shown in megabytes with one decimal and a Turkish comma`() {
        assertEquals("1,9", megabytes(2_000_000))
        assertEquals("3,8", megabytes(4_000_000))
        assertEquals("30,0", megabytes(30 * megabyte))
        assertEquals("12,5", megabytes(12 * megabyte + megabyte / 2))
    }

    @Test
    fun `nothing yet is shown as zero`() {
        assertEquals("0,0", megabytes(0))
    }

    @Test
    fun `the largest package the app downloads keeps one decimal`() {
        assertEquals("200,0", megabytes(200 * megabyte))
    }
}
