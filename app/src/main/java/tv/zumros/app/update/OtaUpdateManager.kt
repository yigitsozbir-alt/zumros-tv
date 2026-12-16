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
import tv.zumros.app.core.update.DownloadProgress
import tv.zumros.app.core.update.PackageReader
import tv.zumros.app.core.update.UpdateDevice
import tv.zumros.app.core.update.UpdateDirectory
import tv.zumros.app.core.update.UpdateDownloader
import tv.zumros.app.core.update.UpdateFeed
import tv.zumros.app.core.update.UpdateLookup
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateVerifier
import java.io.File

/**
 * Offers a published GitHub release as an update. The rules are in `core/update`; this class
 * adds what only the system knows, the installed app and what a file holds as a package, and
 * builds the requests for Android's own screens: its setting for installing apps, and its
 * installer, which asks the viewer itself.
 */
internal class OtaUpdateManager(
    context: Context,
    client: OkHttpClient,
    private val io: CoroutineDispatcher,
    private val feed: UpdateFeed = UpdateFeed(REPOSITORY),
) : UpdateDevice {
    private val app = context.applicationContext
    private val packageManager = app.packageManager
    private val downloader = UpdateDownloader(client, io)
    private val directory = UpdateDirectory(
        File(app.cacheDir, UPDATE_DIRECTORY),
        object : PackageReader {
            override fun installed() = installedFacts()

            override fun archive(file: File) = archiveFacts(file)
        },
        io,
    )

    enum class InstallRequest { STARTED, NEEDS_PERMISSION, UNAVAILABLE }

    override suspend fun check(): UpdateLookup {
        val installed = withContext(io) { installedFacts() } ?: return UpdateLookup.UpToDate
        return feed.lookup(installed.versionCode) { url -> downloader.text(url, UpdateFeed.MAX_JSON_BYTES) }
    }

    override suspend fun download(offer: UpdateOffer, onProgress: (DownloadProgress) -> Unit): File? =
        directory.download.takeIf { downloader.file(offer.apkUrl, it, MAX_APK_BYTES, onProgress) }

    override suspend fun verify(offer: UpdateOffer, file: File): File? = directory.verify(offer, file)

    override suspend fun cleanUp(keep: File?) = directory.cleanUp(keep)

    override fun canRequestInstalls(): Boolean = packageManager.canRequestPackageInstalls()

    /**
     * Android's setting that lets this app install updates; then the same setting's list of all
     * apps, for a device that cannot open it for one app.
     */
    fun installPermissionIntents(): List<Intent> = listOf(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")),
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
    )

    /**
     * Android's installer for a package in the update directory, null for any other file. Not in
     * a new task, so the installer's answer comes back to the screen that opened it; and without
     * `EXTRA_RETURN_RESULT`, so after installing, the installer itself offers to open the new version.
     */
    fun installerIntent(file: File): Intent? {
        if (!directory.holds(file)) return null
        val content = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(content, APK_MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** A newer release that passed every check on its manifest, or null. */
    suspend fun findUpdate(): UpdateOffer? = (check() as? UpdateLookup.Available)?.offer

    /** The offer's package, downloaded and verified, or null. A refused file is deleted. */
    suspend fun downloadAndVerify(offer: UpdateOffer): File? = download(offer) {}?.let { verify(offer, it) }

    fun requestInstall(file: File): InstallRequest {
        if (!directory.holds(file)) return InstallRequest.UNAVAILABLE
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
        const val APK_MIME = "application/vnd.android.package-archive"
        const val MAX_APK_BYTES = 200L * 1024 * 1024
    }
}
