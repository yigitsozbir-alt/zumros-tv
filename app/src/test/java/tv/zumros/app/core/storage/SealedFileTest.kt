package tv.zumros.app.core.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SealedFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val secret = "token=zt1_synthetic; password=s3cret-Pässword; server=tv.example.com"

    private fun sealed(
        file: File = File(folder.root, "account.bin"),
        key: () -> SecretKey? = { this.key },
        magic: ByteArray = MAGIC,
        maxBytes: Long = 64 * 1024,
    ) = SealedFile(file, key, magic, maxBytes)

    private fun plain() = secret.toByteArray(Charsets.UTF_8)

    private fun SealedFile.Content.text(): String? = (this as? SealedFile.Content.Data)?.bytes?.toString(Charsets.UTF_8)

    @Test
    fun `nothing is stored at first`() {
        assertEquals(SealedFile.Content.None, sealed().read())
    }

    @Test
    fun `written bytes read back`() {
        assertTrue(sealed().write(plain()))

        assertEquals(secret, sealed().read().text())
    }

    @Test
    fun `the bytes written are zeroed once sealed`() {
        val bytes = plain()

        sealed().write(bytes)

        assertArrayEquals(ByteArray(bytes.size), bytes)
    }

    @Test
    fun `the file holds nothing in plain text`() {
        val file = File(folder.root, "account.bin")
        sealed(file).write(plain())

        val bytes = file.readBytes()
        for (part in listOf("zt1_synthetic", "s3cret-Pässword", "tv.example.com")) {
            assertFalse(part, String(bytes, Charsets.ISO_8859_1).contains(part))
            assertFalse(part, String(bytes, Charsets.UTF_8).contains(part))
        }
    }

    @Test
    fun `each write uses a fresh nonce`() {
        val file = File(folder.root, "account.bin")
        sealed(file).write(plain())
        val first = file.readBytes()
        sealed(file).write(plain())

        assertFalse(first.contentEquals(file.readBytes()))
    }

    @Test
    fun `a different key cannot read it`() {
        sealed().write(plain())
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertEquals(SealedFile.Content.Unreadable, sealed(key = { otherKey }).read())
    }

    @Test
    fun `a file sealed for another purpose is unreadable`() {
        sealed().write(plain())
        val otherMagic = byteArrayOf('Z'.code.toByte(), 'X'.code.toByte(), 'A'.code.toByte(), 1)

        assertEquals(SealedFile.Content.Unreadable, sealed(magic = otherMagic).read())
    }

    @Test
    fun `a missing key makes it unreadable and writing fail`() {
        sealed().write(plain())

        assertEquals(SealedFile.Content.Unreadable, sealed(key = { null }).read())
        assertFalse(sealed(key = { null }).write(plain()))
        assertEquals(secret, sealed().read().text())
    }

    @Test
    fun `a key that throws is handled like a missing key`() {
        sealed().write(plain())
        val failing: () -> SecretKey? = { throw ProviderException("keystore unavailable") }

        assertEquals(SealedFile.Content.Unreadable, sealed(key = failing).read())
        assertFalse(sealed(key = failing).write(plain()))
    }

    @Test
    fun `a tampered file is unreadable`() {
        val file = File(folder.root, "account.bin")
        sealed(file).write(plain())
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        file.writeBytes(bytes)

        assertEquals(SealedFile.Content.Unreadable, sealed(file).read())
    }

    @Test
    fun `a truncated, empty, foreign or oversized file is unreadable`() {
        val file = File(folder.root, "account.bin")
        sealed(file).write(plain())
        val bytes = file.readBytes()

        for (broken in listOf(bytes.copyOf(10), ByteArray(0), "#EXTM3U\n".toByteArray(), ByteArray(100_000))) {
            file.writeBytes(broken)
            assertEquals(SealedFile.Content.Unreadable, sealed(file).read())
        }
    }

    @Test
    fun `more than the limit is not written`() {
        sealed().write(plain())

        assertFalse(sealed(maxBytes = 16).write(ByteArray(17)))
        assertEquals(secret, sealed().read().text())
    }

    @Test
    fun `deleting removes it`() {
        val file = File(folder.root, "account.bin")
        sealed(file).write(plain())

        sealed(file).delete()

        assertFalse(file.exists())
        assertEquals(SealedFile.Content.None, sealed(file).read())
    }

    @Test
    fun `writing creates the folder`() {
        val file = File(folder.root, "nested/dir/account.bin")

        assertTrue(sealed(file).write(plain()))
        assertEquals(secret, sealed(file).read().text())
    }

    @Test
    fun `writing into an unusable place fails without throwing`() {
        val blocker = folder.newFile("blocker")
        val file = File(blocker, "account.bin")

        assertFalse(sealed(file).write(plain()))
        assertEquals(SealedFile.Content.None, sealed(file).read())
    }

    private companion object {
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
    }
}
