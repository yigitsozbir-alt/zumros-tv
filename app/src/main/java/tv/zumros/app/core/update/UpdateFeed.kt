package tv.zumros.app.core.update

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.string
import java.security.PublicKey

/** An update a release offers, each field already checked against the release it came from. */
internal data class UpdateOffer(
    val tag: String,
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val certificateSha256: String,
    val apkUrl: String,
)

/** Where a release keeps its manifest, the manifest's signature and its package. */
internal data class ReleaseAssets(val tag: String, val manifestUrl: String, val signatureUrl: String, val apkUrl: String)

/**
 * The installed app, as a release is checked against it: [signers] are the SHA-256 fingerprints
 * of its signing certificates, and [releaseKey] is the public key of the only one, the key that
 * signs each release's manifest too; null when the app is not signed by exactly one certificate
 * that can be read.
 */
internal data class InstalledApp(val versionCode: Long, val signers: Set<String>, val releaseKey: PublicKey?) {
    companion object {
        /** From the installed app's signing [certificates], each in DER as Android gives it. */
        fun of(versionCode: Long, certificates: List<ByteArray>) = InstalledApp(
            versionCode = versionCode,
            signers = certificates.map(UpdateVerifier::fingerprint).toSet(),
            releaseKey = certificates.singleOrNull()?.let(ManifestSignature::key),
        )
    }
}

internal enum class UpdateRefusal {
    UNREADABLE,
    MANIFEST_MISSING,
    SIGNATURE_MISSING,
    PACKAGE_MISSING,
    FOREIGN_ADDRESS,
    TAG_MISMATCH,
    INVALID_MANIFEST,
    CHECKSUM_MISMATCH,
    NOT_A_PACKAGE,
    OTHER_APP,
    VERSION_MISMATCH,
    SIGNER_MISMATCH,
    SIGNATURE_INVALID,
}

internal sealed interface ReleaseRead {
    data class Found(val assets: ReleaseAssets) : ReleaseRead
    data class Refused(val reason: UpdateRefusal) : ReleaseRead
}

internal sealed interface UpdateCheck {
    data class Available(val offer: UpdateOffer) : UpdateCheck
    data object UpToDate : UpdateCheck
    data class Refused(val reason: UpdateRefusal) : UpdateCheck
}

/**
 * Reads what a GitHub release of [repository] (`owner/name`) says about an update. Nothing is
 * taken on the release's word alone: both files must sit in that release's own download
 * directory, and the manifest must describe the release it was found in.
 */
internal class UpdateFeed(private val repository: String) {

    val latestReleaseUrl = "https://api.github.com/repos/$repository/releases/latest"

    fun assets(releaseJson: String): ReleaseRead {
        val release = parse(releaseJson, RELEASE_MAX_STRING) ?: return ReleaseRead.Refused(UpdateRefusal.UNREADABLE)
        val tag = release.string("tag_name")?.takeIf(TAG::matches) ?: return ReleaseRead.Refused(UpdateRefusal.UNREADABLE)
        val assets = release.list("assets") ?: return ReleaseRead.Refused(UpdateRefusal.UNREADABLE)
        val addresses = assets.mapNotNull { it.asObject() }
            .associate { it.string("name") to it.string("browser_download_url") }
        val manifest = addresses[MANIFEST_NAME] ?: return ReleaseRead.Refused(UpdateRefusal.MANIFEST_MISSING)
        val signature = addresses[SIGNATURE_NAME] ?: return ReleaseRead.Refused(UpdateRefusal.SIGNATURE_MISSING)
        val apk = addresses[APK_NAME] ?: return ReleaseRead.Refused(UpdateRefusal.PACKAGE_MISSING)
        if (!isOwnAsset(manifest, tag, MANIFEST_NAME) || !isOwnAsset(signature, tag, SIGNATURE_NAME) ||
            !isOwnAsset(apk, tag, APK_NAME)
        ) {
            return ReleaseRead.Refused(UpdateRefusal.FOREIGN_ADDRESS)
        }
        return ReleaseRead.Found(ReleaseAssets(tag, manifest, signature, apk))
    }

    /**
     * What the latest release offers the [installed] app, each file asked of [fetch]: the release,
     * its manifest and the manifest's signature. Only a file that could not be fetched makes it
     * [UpdateLookup.Unreachable]: no release, or one that fails a check, offers nothing.
     */
    suspend fun lookup(
        installed: InstalledApp,
        fetch: suspend (url: String) -> FetchedText,
    ): UpdateLookup {
        val release = when (val read = fetch(latestReleaseUrl)) {
            is FetchedText.Body -> read.text
            FetchedText.Absent -> return UpdateLookup.UpToDate
            FetchedText.Failed -> return UpdateLookup.Unreachable
        }
        val assets = (assets(release) as? ReleaseRead.Found)?.assets ?: return UpdateLookup.UpToDate
        val manifest = when (val read = fetch(assets.manifestUrl)) {
            is FetchedText.Body -> read.text
            FetchedText.Absent -> return UpdateLookup.UpToDate
            FetchedText.Failed -> return UpdateLookup.Unreachable
        }
        val signature = when (val read = fetch(assets.signatureUrl)) {
            is FetchedText.Body -> read.text
            FetchedText.Absent -> return UpdateLookup.UpToDate
            FetchedText.Failed -> return UpdateLookup.Unreachable
        }
        return when (val check = check(assets, manifest, signature, installed)) {
            is UpdateCheck.Available -> UpdateLookup.Available(check.offer)
            UpdateCheck.UpToDate, is UpdateCheck.Refused -> UpdateLookup.UpToDate
        }
    }

    /**
     * What [manifestJson] offers the [installed] app, once [signature] shows that the key that
     * signed the installed app signed it too. Whoever can change the repository's releases, but
     * has not that key, can offer nothing: not a version that holds the app closed, nor a download.
     */
    fun check(
        assets: ReleaseAssets,
        manifestJson: String,
        signature: String,
        installed: InstalledApp,
    ): UpdateCheck {
        val key = installed.releaseKey ?: return UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH)
        // Nothing the manifest says is read before the key's signature over all of it is checked.
        if (!ManifestSignature.verifies(key, manifestJson, signature)) return UpdateCheck.Refused(UpdateRefusal.SIGNATURE_INVALID)
        val manifest = parse(manifestJson, JsonLimits.STRING) ?: return UpdateCheck.Refused(UpdateRefusal.INVALID_MANIFEST)
        if (manifest.string("tag") != assets.tag) return UpdateCheck.Refused(UpdateRefusal.TAG_MISMATCH)
        val versionCode = manifest.long("versionCode")
        val versionName = manifest.string("versionName")
        val sha256 = manifest.string("sha256")?.lowercase()
        val certificate = manifest.string("certificateSha256")?.lowercase()
        if (versionCode == null || versionCode <= 0 ||
            versionName.isNullOrBlank() || assets.tag != "v$versionName" ||
            sha256 == null || !HASH.matches(sha256) ||
            certificate == null || !HASH.matches(certificate) ||
            manifest.string("apk") != APK_NAME
        ) {
            return UpdateCheck.Refused(UpdateRefusal.INVALID_MANIFEST)
        }
        // Android installs an update only over the key that signed the app: a release signed by any
        // other is no update for it, and is not even offered.
        if (installed.signers != setOf(certificate)) return UpdateCheck.Refused(UpdateRefusal.SIGNER_MISMATCH)
        if (versionCode <= installed.versionCode) return UpdateCheck.UpToDate
        return UpdateCheck.Available(UpdateOffer(assets.tag, versionCode, versionName, sha256, certificate, assets.apkUrl))
    }

    private fun isOwnAsset(address: String, tag: String, name: String): Boolean {
        val url = address.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host == HOST && url.port == HttpUrl.defaultPort("https") &&
            url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
            url.encodedPath == "/$repository/releases/download/$tag/$name"
    }

    private fun parse(text: String, maxStringLength: Int): Map<String, Any?>? = try {
        Json.parse(text, maxMembers = JsonLimits.MEMBERS, maxStringLength = maxStringLength).asObject()
    } catch (_: JsonFormatException) {
        null
    }

    private object JsonLimits {
        const val MEMBERS = 2_000
        const val STRING = 1_024
    }

    companion object {
        const val MANIFEST_NAME = "update.json"
        const val SIGNATURE_NAME = "update.json.sig"
        const val APK_NAME = "app-release.apk"

        /** The answers are read whole, so they are bounded before they are parsed. */
        const val MAX_JSON_BYTES = 256L * 1024

        private const val HOST = "github.com"

        /** A release's notes are one string, and may be as long as the whole answer. */
        private const val RELEASE_MAX_STRING = 256 * 1024

        private val TAG = Regex("v[0-9]+\\.[0-9]+\\.[0-9]+([.-][A-Za-z0-9.-]+)?")
        private val HASH = Regex("[a-f0-9]{64}")
    }
}
