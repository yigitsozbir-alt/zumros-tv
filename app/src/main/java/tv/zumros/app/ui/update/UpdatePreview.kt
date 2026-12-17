package tv.zumros.app.ui.update

import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateProblem
import tv.zumros.app.core.update.UpdateState

/**
 * The update screen in one of its states, for the UI showcase in debug builds
 * (`--es update_preview downloading`). The offer is made up, and nothing is checked,
 * downloaded or installed.
 */
internal object UpdatePreview {
    private val offer = UpdateOffer(
        tag = "v0.2.0",
        versionCode = 2,
        versionName = "0.2.0",
        sha256 = "0".repeat(64),
        certificateSha256 = "0".repeat(64),
        apkUrl = "https://example.invalid/zumros-tv/app-release.apk",
    )

    private const val MEGABYTE = 1024L * 1024

    fun named(name: String?): UpdateState.Blocking? = when (name) {
        "offered" -> UpdateState.Offered(offer)
        "downloading" -> UpdateState.Downloading(offer, received = 25 * MEGABYTE / 2, total = 30 * MEGABYTE)
        "download_failed" -> UpdateState.Failed(offer, UpdateProblem.DOWNLOAD)
        "not_installed" -> UpdateState.Failed(offer, UpdateProblem.NOT_INSTALLED)
        "not_installed_again" -> UpdateState.Failed(offer, UpdateProblem.NOT_INSTALLED, attempts = 2)
        "unavailable" -> UpdateState.Failed(offer, UpdateProblem.INSTALL_UNAVAILABLE)
        else -> null
    }
}
