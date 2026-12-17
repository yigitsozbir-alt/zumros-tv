package tv.zumros.app.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateVerifierTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val hash = "ab".repeat(32)
    private val ownCertificate = "cd".repeat(32)
    private val otherCertificate = "ef".repeat(32)
    private val offer = UpdateOffer("v0.2.0", 2, "0.2.0", hash, ownCertificate, "https://example.com/app-release.apk")
    private val installed = ApkFacts("tv.example.app", 1, "0.1.0", setOf(ownCertificate))
    private val downloaded = ApkFacts("tv.example.app", 2, "0.2.0", setOf(ownCertificate))

    private fun refusal(
        fileSha256: String = hash,
        archive: ApkFacts? = downloaded,
        installed: ApkFacts = this.installed,
    ): UpdateRefusal? = UpdateVerifier.refusal(offer, fileSha256, archive, installed)

    @Test
    fun `the package the manifest describes, signed like the installed app, is accepted`() {
        assertNull(refusal())
    }

    @Test
    fun `a file with another hash is refused`() {
        assertEquals(UpdateRefusal.CHECKSUM_MISMATCH, refusal(fileSha256 = "00".repeat(32)))
    }

    @Test
    fun `the hash is compared whatever its case`() {
        assertNull(refusal(fileSha256 = hash.uppercase()))
    }

    @Test
    fun `a file with another hash is refused before anything else is read from it`() {
        assertEquals(UpdateRefusal.CHECKSUM_MISMATCH, refusal(fileSha256 = "00".repeat(32), archive = null))
    }

    @Test
    fun `a file that is not a package is refused`() {
        assertEquals(UpdateRefusal.NOT_A_PACKAGE, refusal(archive = null))
    }

    @Test
    fun `another app's package is refused`() {
        assertEquals(UpdateRefusal.OTHER_APP, refusal(archive = downloaded.copy(packageName = "tv.example.other")))
    }

    @Test
    fun `a package of another version than the manifest states is refused`() {
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(archive = downloaded.copy(versionCode = 3)))
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(archive = downloaded.copy(versionCode = 1)))
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(archive = downloaded.copy(versionName = "0.2.1")))
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(archive = downloaded.copy(versionName = null)))
    }

    @Test
    fun `a package that is not newer than the installed app is refused`() {
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(installed = installed.copy(versionCode = 2)))
        assertEquals(UpdateRefusal.VERSION_MISMATCH, refusal(installed = installed.copy(versionCode = 3)))
    }

    @Test
    fun `a package signed with another key is refused`() {
        assertEquals(UpdateRefusal.SIGNER_MISMATCH, refusal(archive = downloaded.copy(signers = setOf(otherCertificate))))
    }

    @Test
    fun `a package signed with the manifest's key is refused when the installed app has another`() {
        assertEquals(UpdateRefusal.SIGNER_MISMATCH, refusal(installed = installed.copy(signers = setOf(otherCertificate))))
    }

    @Test
    fun `a package and an installed app that agree with each other but not with the manifest are refused`() {
        assertEquals(
            UpdateRefusal.SIGNER_MISMATCH,
            refusal(
                archive = downloaded.copy(signers = setOf(otherCertificate)),
                installed = installed.copy(signers = setOf(otherCertificate)),
            ),
        )
    }

    @Test
    fun `a package with a second signer is refused`() {
        val both = setOf(ownCertificate, otherCertificate)
        assertEquals(UpdateRefusal.SIGNER_MISMATCH, refusal(archive = downloaded.copy(signers = both)))
        assertEquals(UpdateRefusal.SIGNER_MISMATCH, refusal(archive = downloaded.copy(signers = both), installed = installed.copy(signers = both)))
    }

    @Test
    fun `a package without a signer is refused`() {
        assertEquals(UpdateRefusal.SIGNER_MISMATCH, refusal(archive = downloaded.copy(signers = emptySet())))
        assertEquals(
            UpdateRefusal.SIGNER_MISMATCH,
            refusal(archive = downloaded.copy(signers = emptySet()), installed = installed.copy(signers = emptySet())),
        )
    }

    @Test
    fun `a file's hash is the SHA-256 of its bytes`() {
        val empty = folder.newFile("empty")
        val text = folder.newFile("text").apply { writeText("abc") }
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", UpdateVerifier.sha256(empty))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateVerifier.sha256(text))
    }

    @Test
    fun `a certificate's fingerprint is the SHA-256 of its bytes, in small letters`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdateVerifier.fingerprint("abc".toByteArray()),
        )
    }
}
