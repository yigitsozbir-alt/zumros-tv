package tv.zumros.app.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.update.TestReleaseKeys.other
import tv.zumros.app.core.update.TestReleaseKeys.release
import tv.zumros.app.core.update.TestReleaseKeys.sign
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class ManifestSignatureTest {

    private val manifest = "{\n  \"tag\": \"v0.2.0\",\n  \"versionCode\": 2\n}\n"

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/update/$name")) { "fixture $name missing" }.use { it.readBytes() }

    @Test
    fun `a manifest signed with the release key is verified with its public key`() {
        assertTrue(ManifestSignature.verifies(release.public, manifest, sign(manifest)))
    }

    @Test
    fun `the line break that ends the signature file is not part of the signature`() {
        assertTrue(ManifestSignature.verifies(release.public, manifest, sign(manifest).trimEnd()))
        assertTrue(ManifestSignature.verifies(release.public, manifest, sign(manifest).trimEnd() + "\r\n"))
    }

    @Test
    fun `a manifest changed in any way does not verify`() {
        val signature = sign(manifest)
        for (changed in listOf(manifest.replace("2\n}", "3\n}"), manifest.trimEnd(), manifest + " ", "\uFEFF" + manifest, "")) {
            assertFalse(changed, ManifestSignature.verifies(release.public, changed, signature))
        }
    }

    /** The purpose line keeps anything else the key signs from passing as a manifest's signature. */
    @Test
    fun `a signature over the bare manifest, or for another purpose, does not verify`() {
        assertFalse(ManifestSignature.verifies(release.public, manifest, sign(manifest, purpose = "")))
        assertFalse(ManifestSignature.verifies(release.public, manifest, sign(manifest, purpose = "ZUMROS TV update manifest v2\n")))
    }

    @Test
    fun `a manifest signed with another key does not verify`() {
        assertFalse(ManifestSignature.verifies(release.public, manifest, sign(manifest, key = other.private)))
    }

    @Test
    fun `anything that is not a whole signature does not verify`() {
        val signature = sign(manifest).trimEnd()
        val noise = Base64.getEncoder().encodeToString(ByteArray(256) { it.toByte() })
        val texts = listOf(
            "", "\n", " ", "not base64!", signature.drop(4), signature + signature, noise,
            signature.chunked(76).joinToString("\n"), "A".repeat(ManifestSignature.MAX_LENGTH + 4),
        )
        for (text in texts) {
            assertFalse(text.take(24), ManifestSignature.verifies(release.public, manifest, text))
        }
    }

    @Test
    fun `an elliptic-curve release key's signature verifies too`() {
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertTrue(ManifestSignature.verifies(ec.public, manifest, sign(manifest, key = ec.private, algorithm = "SHA256withECDSA")))
        assertFalse(ManifestSignature.verifies(ec.public, manifest, sign(manifest)))
    }

    /**
     * The fixture was signed by `tools/release/sign-manifest.sh`, with openssl, by a key since
     * thrown away: the release workflow's signature, read as the app reads it.
     */
    @Test
    fun `the release workflow's signature is verified with the certificate of the key that made it`() {
        val key = checkNotNull(ManifestSignature.key(fixture("test-release.crt")))
        val text = String(fixture("update.json"), Charsets.UTF_8)
        val signature = String(fixture("update.json.sig"), Charsets.UTF_8)
        assertTrue(ManifestSignature.verifies(key, text, signature))
        assertFalse(ManifestSignature.verifies(key, text.replace("\"versionCode\": 2", "\"versionCode\": 3"), signature))
        assertFalse(ManifestSignature.verifies(release.public, text, signature))
    }

    @Test
    fun `the key is read from a certificate in DER as Android gives it, or in PEM`() {
        val pem = fixture("test-release.crt")
        val der = Base64.getMimeDecoder().decode(
            String(pem, Charsets.US_ASCII).lines().filterNot { it.startsWith("-----") }.joinToString(""),
        )
        assertEquals(ManifestSignature.key(pem), ManifestSignature.key(der))
        assertEquals("RSA", ManifestSignature.key(der)?.algorithm)
    }

    @Test
    fun `what is not a certificate gives no key`() {
        assertNull(ManifestSignature.key(ByteArray(0)))
        assertNull(ManifestSignature.key("not a certificate".toByteArray()))
        assertNull(ManifestSignature.key(fixture("test-release.crt").copyOf(200)))
    }
}
