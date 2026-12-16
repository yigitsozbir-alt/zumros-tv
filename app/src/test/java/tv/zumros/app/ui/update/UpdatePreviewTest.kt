package tv.zumros.app.ui.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.update.UpdateProblem
import tv.zumros.app.core.update.UpdateState

class UpdatePreviewTest {

    @Test
    fun `each preview is one of the screen's states`() {
        assertTrue(UpdatePreview.named("offered") is UpdateState.Offered)
        val downloading = UpdatePreview.named("downloading") as UpdateState.Downloading
        assertEquals(41, downloading.percent)
        assertEquals(UpdateProblem.DOWNLOAD, (UpdatePreview.named("download_failed") as UpdateState.Failed).problem)
        assertEquals(UpdateProblem.NOT_INSTALLED, (UpdatePreview.named("not_installed") as UpdateState.Failed).problem)
        assertEquals(UpdateProblem.INSTALL_UNAVAILABLE, (UpdatePreview.named("unavailable") as UpdateState.Failed).problem)
    }

    @Test
    fun `the made-up offer points nowhere real`() {
        val offer = checkNotNull(UpdatePreview.named("offered")).offer
        assertTrue(offer.apkUrl, offer.apkUrl.startsWith("https://example.invalid/"))
    }

    @Test
    fun `no name or an unknown one shows no update`() {
        assertNull(UpdatePreview.named(null))
        assertNull(UpdatePreview.named("installed"))
    }
}
