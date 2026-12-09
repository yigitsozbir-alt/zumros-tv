package tv.zumros.app.data.credentials

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.xtream.StoredAccount
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamAccountStore
import tv.zumros.app.core.xtream.XtreamOutput
import java.io.File
import java.security.KeyStore

/** The account store with a real Android Keystore key: proves the key works for AES-GCM on this platform. */
@RunWith(AndroidJUnit4::class)
class KeystoreAccountStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "keystore-test/account.bin")
    private val account = XtreamAccount("http://tv.example.com:8080", "viewer", "s3cret", XtreamOutput.HLS)

    @After
    fun tearDown() {
        file.parentFile?.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }

    @Test
    fun anAccountRoundTripsThroughTheKeystore() = runBlocking {
        val store = XtreamAccountStore(file, { KeystoreKeys.aesKey(ALIAS) }, Dispatchers.IO)

        assertTrue(store.save(account))

        assertEquals(StoredAccount.Available(account), store.load())
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(account.password))
    }

    @Test
    fun theKeyIsCreatedOnFirstUseAndStaysInTheKeystore() {
        assertNotNull(KeystoreKeys.aesKey(ALIAS))

        assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(ALIAS))
    }

    @Test
    fun aDeletedKeyMakesTheSavedAccountUnreadable() = runBlocking {
        val store = XtreamAccountStore(file, { KeystoreKeys.aesKey(ALIAS) }, Dispatchers.IO)
        store.save(account)

        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)

        assertEquals(StoredAccount.Unreadable, store.load())
    }

    private companion object {
        const val ALIAS = "zumros-test-account-key"
    }
}
