package tv.zumros.app.core.update

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64

/** Keys made for the tests: [release] stands for the release key, [other] for any other key. */
internal object TestReleaseKeys {
    val release: KeyPair by lazy { rsa() }
    val other: KeyPair by lazy { rsa() }

    /** [manifest]'s signature as `tools/release/sign-manifest.sh` writes it, one line of base64. */
    fun sign(
        manifest: String,
        key: PrivateKey = release.private,
        purpose: String = ManifestSignature.PURPOSE,
        algorithm: String = "SHA256withRSA",
    ): String = Signature.getInstance(algorithm).run {
        initSign(key)
        update((purpose + manifest).toByteArray(Charsets.UTF_8))
        Base64.getEncoder().encodeToString(sign()) + "\n"
    }

    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
}
