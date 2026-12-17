package tv.zumros.app.core.update

import java.io.File
import java.security.MessageDigest

/** What a package says about itself; [signers] are SHA-256 fingerprints of its certificates. */
internal data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val signers: Set<String>,
)

internal object UpdateVerifier {

    /**
     * Why a downloaded file must not be handed to the installer, or null when it may be.
     * [archive] is what the system reads from the file, null when it reads no package there.
     * The key has to agree three ways: the manifest, the file, and the app that is installed.
     */
    fun refusal(offer: UpdateOffer, fileSha256: String, archive: ApkFacts?, installed: ApkFacts): UpdateRefusal? = when {
        !fileSha256.equals(offer.sha256, ignoreCase = true) -> UpdateRefusal.CHECKSUM_MISMATCH
        archive == null -> UpdateRefusal.NOT_A_PACKAGE
        archive.packageName != installed.packageName -> UpdateRefusal.OTHER_APP
        archive.versionCode != offer.versionCode ||
            archive.versionName != offer.versionName ||
            archive.versionCode <= installed.versionCode -> UpdateRefusal.VERSION_MISMATCH
        archive.signers.size != 1 ||
            archive.signers.single() != offer.certificateSha256 ||
            archive.signers != installed.signers -> UpdateRefusal.SIGNER_MISMATCH
        else -> null
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return hex(digest.digest())
    }

    fun fingerprint(certificate: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(certificate))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
