package tv.zumros.app.core.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Pbkdf2Test {

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `matches the RFC 7914 test vectors`() {
        assertArrayEquals(
            hex(
                "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                    "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
            ),
            Pbkdf2.sha256("passwd".toByteArray(), "salt".toByteArray(), iterations = 1, length = 64),
        )
        assertArrayEquals(
            hex(
                "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56" +
                    "a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d",
            ),
            Pbkdf2.sha256("Password".toByteArray(), "NaCl".toByteArray(), iterations = 80_000, length = 64),
        )
    }

    @Test
    fun `agrees with the platform implementation for a non-ASCII password`() {
        val password = "Zümra şifresi ğ"
        val salt = ByteArray(16) { it.toByte() }

        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 1_000, 256)).encoded

        assertArrayEquals(expected, Pbkdf2.sha256(password.toByteArray(Charsets.UTF_8), salt, 1_000))
        assertEquals(32, expected.size)
    }
}
