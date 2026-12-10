package tv.zumros.app.data.credentials

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.storage.SealedFile
import java.io.File
import java.security.KeyStore

/** The sealed account file with a real Android Keystore key: proves the key works for AES-GCM on this platform. */
@RunWith(AndroidJUnit4::class)
class KeystoreAccountStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "keystore-test/account.bin")
    private val secret = "token=zt1_synthetic; password=s3cret"

    private fun sealed() = SealedFile(file, { KeystoreKeys.aesKey(ALIAS) }, MAGIC, MAX_BYTES)

    @After
    fun tearDown() {
        file.parentFile?.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }

    @Test
    fun contentRoundTripsThroughTheKeystore() {
        assertTrue(sealed().write(secret.toByteArray()))

        val content = sealed().read() as SealedFile.Content.Data
        assertEquals(secret, String(content.bytes))
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("zt1_synthetic"))
    }

    @Test
    fun theKeyIsCreatedOnFirstUseAndStaysInTheKeystore() {
        assertNotNull(KeystoreKeys.aesKey(ALIAS))

        assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(ALIAS))
    }

    @Test
    fun aDeletedKeyMakesTheFileUnreadable() {
        sealed().write(secret.toByteArray())

        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)

        assertEquals(SealedFile.Content.Unreadable, sealed().read())
    }

    private companion object {
        const val ALIAS = "zumros-test-account-key"
        const val MAX_BYTES = 64L * 1024
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
    }
}
