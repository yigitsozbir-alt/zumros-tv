package tv.zumros.app.core.xtream

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class XtreamAccountStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val account = XtreamAccount(
        server = "http://tv.example.com:8080",
        username = "viewer",
        password = "s3cret-Pässword",
        output = XtreamOutput.HLS,
        alternateOutput = XtreamOutput.TS,
    )

    private fun store(file: File = File(folder.root, "account.bin"), key: () -> SecretKey? = { this.key }) =
        XtreamAccountStore(file, key, dispatcher)

    @Test
    fun `nothing is stored at first`() = runTest(dispatcher) {
        assertEquals(StoredAccount.None, store().load())
    }

    @Test
    fun `a saved account reads back`() = runTest(dispatcher) {
        assertTrue(store().save(account))

        assertEquals(StoredAccount.Available(account), store().load())
    }

    @Test
    fun `an account without an alternate format reads back without one`() = runTest(dispatcher) {
        val single = account.copy(alternateOutput = null)
        assertTrue(store().save(single))

        assertEquals(StoredAccount.Available(single), store().load())
    }

    @Test
    fun `a file written before alternate formats existed still reads`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        file.writeBytes(sealedInFirstLayout(account.server, account.username, account.password, "HLS"))

        assertEquals(StoredAccount.Available(account.copy(alternateOutput = null)), store(file).load())
    }

    /** The account file as the first version wrote it: four UTF fields, sealed with AES-GCM. */
    private fun sealedInFirstLayout(vararg fields: String): ByteArray {
        val magic = byteArrayOf('Z'.code.toByte(), 'X'.code.toByte(), 'A'.code.toByte(), 1)
        val plain = ByteArrayOutputStream().also { buffer -> DataOutputStream(buffer).use { out -> fields.forEach(out::writeUTF) } }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(magic)
        val sealed = cipher.doFinal(plain.toByteArray())
        return magic + byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + sealed
    }

    @Test
    fun `the file holds neither the password nor the username in plain text`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        store(file).save(account)

        val bytes = file.readBytes()
        for (secret in listOf(account.password, account.username, "tv.example.com")) {
            assertFalse(secret, String(bytes, Charsets.ISO_8859_1).contains(secret))
            assertFalse(secret, String(bytes, Charsets.UTF_8).contains(secret))
        }
    }

    @Test
    fun `each save uses a fresh nonce`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        store(file).save(account)
        val first = file.readBytes()
        store(file).save(account)

        assertFalse(first.contentEquals(file.readBytes()))
    }

    @Test
    fun `a different key cannot read the account`() = runTest(dispatcher) {
        store().save(account)
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertEquals(StoredAccount.Unreadable, store(key = { otherKey }).load())
    }

    @Test
    fun `a missing key makes the account unreadable and saving fail`() = runTest(dispatcher) {
        store().save(account)

        assertEquals(StoredAccount.Unreadable, store(key = { null }).load())
        assertFalse(store(key = { null }).save(account))
    }

    @Test
    fun `a tampered file is unreadable`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        store(file).save(account)
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        file.writeBytes(bytes)

        assertEquals(StoredAccount.Unreadable, store(file).load())
    }

    @Test
    fun `a truncated, empty or foreign file is unreadable`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        store(file).save(account)
        val bytes = file.readBytes()

        for (broken in listOf(bytes.copyOf(10), ByteArray(0), "#EXTM3U\n".toByteArray(), ByteArray(100_000))) {
            file.writeBytes(broken)
            assertEquals(StoredAccount.Unreadable, store(file).load())
        }
    }

    @Test
    fun `clearing removes the account`() = runTest(dispatcher) {
        val file = File(folder.root, "account.bin")
        store(file).save(account)

        store(file).clear()

        assertFalse(file.exists())
        assertEquals(StoredAccount.None, store(file).load())
    }

    @Test
    fun `saving creates the folder`() = runTest(dispatcher) {
        val file = File(folder.root, "nested/dir/account.bin")

        assertTrue(store(file).save(account))
        assertEquals(StoredAccount.Available(account), store(file).load())
    }

    @Test
    fun `saving into an unusable place fails without throwing`() = runTest(dispatcher) {
        val blocker = folder.newFile("blocker")
        val file = File(blocker, "account.bin")

        assertFalse(store(file).save(account))
        assertEquals(StoredAccount.None, store(file).load())
    }

    @Test
    fun `a key that throws is handled like a missing key`() = runTest(dispatcher) {
        store().save(account)
        val failing: () -> SecretKey? = { throw java.security.ProviderException("keystore unavailable") }

        assertEquals(StoredAccount.Unreadable, store(key = failing).load())
        assertFalse(store(key = failing).save(account))
    }

    @Test
    fun `the account's string form never shows the password`() {
        assertFalse(StoredAccount.Available(account).toString().contains(account.password))
    }
}
