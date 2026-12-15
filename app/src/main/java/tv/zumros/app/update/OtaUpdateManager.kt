package tv.zumros.app.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import tv.zumros.app.core.update.ApkFacts
import tv.zumros.app.core.update.ReleaseRead
import tv.zumros.app.core.update.UpdateCheck
import tv.zumros.app.core.update.UpdateDownloader
import tv.zumros.app.core.update.UpdateFeed
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateVerifier
import java.io.File

/**
 * Offers a published GitHub release as an update. The rules are in `core/update`; this class
 * adds what only the system knows, the installed app and what a file holds as a package, and
 * hands a verified file to the system's installer, which asks the viewer itself.
 */
internal class OtaUpdateManager(
    context: Context,
    client: OkHttpClient,
    private val io: CoroutineDispatcher,
    private val feed: UpdateFeed = UpdateFeed(REPOSITORY),
) {
    private val app = context.applicationContext
    private val packageManager = app.packageManager
    private val downloader = UpdateDownloader(client, io)
    private val directory = File(app.cacheDir, UPDATE_DIRECTORY)

    enum class InstallRequest { STARTED, NEEDS_PERMISSION, UNAVAILABLE }

    /** A newer release that passed every check on its manifest, or null. */
    suspend fun findUpdate(): UpdateOffer? {
        val installed = installedFacts() ?: return null
        val release = downloader.text(feed.latestReleaseUrl, UpdateFeed.MAX_JSON_BYTES) ?: return null
        val assets = (feed.assets(release) as? ReleaseRead.Found)?.assets ?: return null
        val manifest = downloader.text(assets.manifestUrl, UpdateFeed.MAX_JSON_BYTES) ?: return null
        return (feed.check(assets, manifest, installed.versionCode) as? UpdateCheck.Available)?.offer
    }

    /** The offer's package, downloaded and verified, or null. A refused file is deleted. */
    suspend fun downloadAndVerify(offer: UpdateOffer): File? {
        val downloaded = File(directory, DOWNLOAD_NAME)
        if (!downloader.file(offer.apkUrl, downloaded, MAX_APK_BYTES)) return null
        return withContext(io) {
            val installed = installedFacts()
            val verified = File(directory, "zumros-${offer.versionCode}.apk")
            val accepted = installed != null &&
                UpdateVerifier.refusal(offer, UpdateVerifier.sha256(downloaded), archiveFacts(downloaded), installed) == null &&
                (!verified.exists() || verified.delete()) &&
                downloaded.renameTo(verified)
            if (!accepted) downloaded.delete()
            verified.takeIf { accepted }
        }
    }

    fun requestInstall(file: File): InstallRequest {
        if (!file.isFile || file.canonicalFile.parentFile != directory.canonicalFile) return InstallRequest.UNAVAILABLE
        return try {
            if (!packageManager.canRequestPackageInstalls()) {
                val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                app.startActivity(settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                InstallRequest.NEEDS_PERMISSION
            } else {
                val content = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val installer = Intent(Intent.ACTION_VIEW).setDataAndType(content, APK_MIME)
                app.startActivity(installer.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                InstallRequest.STARTED
            }
        } catch (_: ActivityNotFoundException) {
            // A TV without a screen for either of the two.
            InstallRequest.UNAVAILABLE
        }
    }

    fun installedFacts(): ApkFacts? = try {
        facts(packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES))
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** What the system reads from [file] as a package, null when it reads none. */
    fun archiveFacts(file: File): ApkFacts? =
        packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)?.let(::facts)

    // The certificate that signs the package now, not the keys it was rotated from.
    private fun facts(info: PackageInfo) = ApkFacts(
        packageName = info.packageName,
        versionCode = info.longVersionCode,
        versionName = info.versionName,
        signers = info.signingInfo?.apkContentsSigners.orEmpty()
            .map { UpdateVerifier.fingerprint(it.toByteArray()) }.toSet(),
    )

    private companion object {
        const val REPOSITORY = "yigitsozbir-alt/zumros-tv"
        const val UPDATE_DIRECTORY = "updates"
        const val DOWNLOAD_NAME = "download.tmp"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val MAX_APK_BYTES = 200L * 1024 * 1024
    }
}
