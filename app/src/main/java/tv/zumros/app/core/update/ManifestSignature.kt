package tv.zumros.app.core.update

import java.io.ByteArrayInputStream
import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.Base64

/**
 * The release key's word for an update manifest: `update.json.sig` beside `update.json`, one
 * line of base64, as `tools/release/sign-manifest.sh` writes it. The key signs, with SHA-256 and
 * its own algorithm, [PURPOSE] followed by the manifest's bytes; [PURPOSE] keeps a signature the
 * key made for anything else, such as the package itself, from passing for a manifest's.
 */
internal object ManifestSignature {
    const val PURPOSE = "ZUMROS TV update manifest v1\n"

    /** Base64 of a signature by an 8192-bit key, with room for the line break. */
    const val MAX_LENGTH = 1_400

    /**
     * Whether [key] signed [manifest] as it stands, byte for byte in UTF-8. A signature that is
     * not one line of base64, or that the key's algorithm cannot read, is no signature.
     */
    fun verifies(key: PublicKey, manifest: String, signature: String): Boolean {
        val text = signature.trimEnd('\n', '\r')
        if (text.isEmpty() || text.length > MAX_LENGTH) return false
        val algorithm = when (key.algorithm) {
            "RSA" -> "SHA256withRSA"
            "EC" -> "SHA256withECDSA"
            else -> return false
        }
        return try {
            val bytes = Base64.getDecoder().decode(text)
            Signature.getInstance(algorithm).run {
                initVerify(key)
                update(PURPOSE.toByteArray(Charsets.UTF_8))
                update(manifest.toByteArray(Charsets.UTF_8))
                verify(bytes)
            }
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /** The public key of an X.509 [certificate], in DER as Android gives it or in PEM; null when it is none. */
    fun key(certificate: ByteArray): PublicKey? = try {
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certificate)).publicKey
    } catch (_: GeneralSecurityException) {
        null
    }
}
