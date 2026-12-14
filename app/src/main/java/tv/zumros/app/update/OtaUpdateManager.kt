package tv.zumros.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/**
 * Downloads only a published GitHub Release. Before Android is asked to install it, this class
 * checks the manifest hash, package/version, and the APK signer against the installed signer.
 * A signed URL or APK is never persisted outside this app's private cache.
 */
class OtaUpdateManager(
    context: Context,
    private val client: OkHttpClient = OkHttpClient(),
) {
    private val app = context.applicationContext
    private val packageManager = app.packageManager

    data class Update(
        val tag: String,
        val versionCode: Long,
        val versionName: String,
        val sha256: String,
        val certificateSha256: String,
        val apkUrl: String,
    )

    enum class InstallRequest { STARTED, NEEDS_PERMISSION }

    suspend fun findUpdate(): Update? = withContext(Dispatchers.IO) {
        val release = getJson(LATEST_RELEASE_URL)
        val assets = release.optJSONArray("assets") ?: throw IOException("Release assets are missing")
        var manifestUrl: String? = null
        var apkUrl: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            when (asset.optString("name")) {
                MANIFEST_NAME -> manifestUrl = asset.optString("browser_download_url")
                APK_NAME -> apkUrl = asset.optString("browser_download_url")
            }
        }
        val manifestUri = manifestUrl?.let(Uri::parse)
            ?: throw IOException("Update manifest is missing")
        requireGithubReleaseUrl(manifestUri)
        val manifest = getJson(manifestUri.toString())
        val tag = manifest.optString("tag")
        if (tag != release.optString("tag_name")) throw IOException("Update manifest does not match its release")
        val expectedManifestPath = "/yigitsozbir-alt/zumros-tv/releases/download/$tag/$MANIFEST_NAME"
        if (manifestUri.path != expectedManifestPath) throw IOException("Update manifest URL does not match its release tag")
        val releaseApkUri = apkUrl?.let(Uri::parse)
            ?: throw IOException("Release APK asset is missing")
        requireGithubReleaseUrl(releaseApkUri)
        val expectedApkPath = "/yigitsozbir-alt/zumros-tv/releases/download/$tag/$APK_NAME"
        if (releaseApkUri.path != expectedApkPath) throw IOException("Release APK URL does not match its tag")
        val versionCode = manifest.optLong("versionCode", -1L)
        val versionName = manifest.optString("versionName")
        val hash = manifest.optString("sha256").lowercase(Locale.ROOT)
        val certHash = manifest.optString("certificateSha256").lowercase(Locale.ROOT)
        val apkName = manifest.optString("apk")
        if (!tag.matches(Regex("v[0-9]+\\.[0-9]+\\.[0-9]+([.-][A-Za-z0-9.-]+)?")) ||
            versionCode <= 0 || versionName.isBlank() || tag != "v$versionName" ||
            !hash.matches(Regex("[a-f0-9]{64}")) ||
            !certHash.matches(Regex("[a-f0-9]{64}")) ||
            apkName != APK_NAME
        ) throw IOException("Update manifest is invalid")
        val current = currentPackageInfo()
        if (versionCode <= current.longVersionCode) return@withContext null
        Update(tag, versionCode, versionName, hash, certHash, releaseApkUri.toString())
    }

    suspend fun downloadAndVerify(update: Update): File = withContext(Dispatchers.IO) {
        val url = Uri.parse(update.apkUrl)
        requireGithubReleaseUrl(url)
        val directory = File(app.cacheDir, UPDATE_DIRECTORY).apply { mkdirs() }
        val destination = File(directory, "zumros-${update.versionCode}.apk")
        val temporary = File(directory, "download.tmp")
        try {
            val request = Request.Builder().url(update.apkUrl).header("Accept", "application/octet-stream").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Update download failed (HTTP ${response.code})")
                val body = response.body ?: throw IOException("Update download is empty")
                if (body.contentLength() > MAX_APK_BYTES) throw IOException("Update package is too large")
                body.byteStream().use { input ->
                    temporary.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_APK_BYTES) throw IOException("Update package is too large")
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            val actualHash = sha256(temporary)
            if (!actualHash.equals(update.sha256, ignoreCase = true)) {
                throw IOException("Update package checksum does not match")
            }
            val archive = packageManager.getPackageArchiveInfo(
                temporary.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES,
            ) ?: throw IOException("Downloaded package is not a valid Android app")
            if (archive.packageName != app.packageName) throw IOException("Update belongs to another app")
            if (archive.longVersionCode != update.versionCode ||
                archive.versionName != update.versionName
            ) throw IOException("Update version does not match its manifest")
            val expectedSigners = signerDigests(archive)
            val installedSigners = signerDigests(currentPackageInfo())
            if (expectedSigners.size != 1 ||
                expectedSigners.single() != update.certificateSha256 ||
                expectedSigners != installedSigners
            ) throw IOException("Update signing certificate does not match this installation")
            if (!destination.delete() && destination.exists()) throw IOException("Cannot replace cached update")
            if (!temporary.renameTo(destination)) throw IOException("Cannot save verified update")
            destination
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    fun requestInstall(file: File): InstallRequest {
        if (!file.isFile || !file.canonicalPath.startsWith(File(app.cacheDir, UPDATE_DIRECTORY).canonicalPath + File.separator)) {
            throw IOException("Update file is not in the private update cache")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${app.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(settings)
            return InstallRequest.NEEDS_PERMISSION
        }
        val contentUri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        val installer = Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri, APK_MIME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.startActivity(installer)
        return InstallRequest.STARTED
    }

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ZUMROS-TV-Updater")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Update service returned HTTP ${response.code}")
            val body = response.body?.string()?.takeIf { it.length <= MAX_JSON_CHARS }
                ?: throw IOException("Update service returned an empty response")
            return try {
                JSONObject(body)
            } catch (_: Exception) {
                throw IOException("Update service returned invalid JSON")
            }
        }
    }

    private fun currentPackageInfo(): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                app.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: throw IOException("Package signing information is missing")
        // Compare the certificate currently signing the APK, not the historical lineage.
        val certificates = signing.apkContentsSigners
        if (certificates.isEmpty()) throw IOException("Package signing certificate is missing")
        return certificates.map { certificate ->
            MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }.toSet()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun requireGithubReleaseUrl(uri: Uri) {
        if (uri.scheme != "https" || uri.host != "github.com" ||
            !uri.path.orEmpty().startsWith("/yigitsozbir-alt/zumros-tv/releases/")
        ) throw IOException("Update URL is not an official ZUMROS TV GitHub Release asset")
    }

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/yigitsozbir-alt/zumros-tv/releases/latest"
        const val MANIFEST_NAME = "update.json"
        const val APK_NAME = "app-release.apk"
        const val UPDATE_DIRECTORY = "updates"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val MAX_JSON_CHARS = 256 * 1024
        const val MAX_APK_BYTES = 200L * 1024 * 1024
    }
}
