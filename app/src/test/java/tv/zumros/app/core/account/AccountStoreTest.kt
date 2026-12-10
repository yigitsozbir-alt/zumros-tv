package tv.zumros.app.core.account

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.remote.Catalog
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.RemoteUser
import tv.zumros.app.core.remote.Role
import tv.zumros.app.core.storage.SealedFile
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamOutput
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class AccountStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val file get() = File(folder.root, "account.bin")

    private val account = Account(
        server = "https://tv.example.com",
        token = "zt1_synthetic-device-token",
        user = RemoteUser(id = "u2", username = "zumra", displayName = "Zümra", role = Role.USER),
        deviceId = "d7",
        catalog = Catalog(
            revision = "12",
            etag = "W/\"c12\"",
            sources = listOf(
                CatalogSource("s1", "News", position = 1, version = 3, CatalogSource.Config.M3u("https://lists.example.com/news.m3u?key=abc")),
                CatalogSource(
                    "s2",
                    "Provider",
                    position = 0,
                    version = 1,
                    CatalogSource.Config.Xtream(XtreamAccount("http://xtream.example.com:8080", "viewer", "s3cret-Pässword")),
                ),
            ),
        ),
        local = mapOf("s2" to SourceLocal(cachedVersion = 1, xtreamOutput = XtreamOutput.HLS, xtreamAlternate = XtreamOutput.TS)),
        clockOffsetMs = -1_250,
    )

    private fun store(key: () -> SecretKey? = { this.key }) =
        AccountStore(SealedFile(file, key, MAGIC, 64 * 1024), dispatcher)

    @Test
    fun `nothing is stored at first`() = runTest(dispatcher) {
        assertEquals(StoredAccountState.None, store().load())
    }

    @Test
    fun `a saved account reads back whole`() = runTest(dispatcher) {
        assertTrue(store().save(account))

        assertEquals(StoredAccountState.Available(account), store().load())
    }

    @Test
    fun `an account that has not received its catalog yet reads back`() = runTest(dispatcher) {
        val fresh = account.copy(catalog = null, local = emptyMap())
        store().save(fresh)

        assertEquals(StoredAccountState.Available(fresh), store().load())
    }

    @Test
    fun `the file shows neither the token nor any source address or sign-in`() = runTest(dispatcher) {
        store().save(account)

        val text = String(file.readBytes(), Charsets.ISO_8859_1)
        for (secret in listOf("zt1_synthetic", "lists.example.com", "xtream.example.com", "viewer", "s3cret")) {
            assertFalse(secret, text.contains(secret))
        }
    }

    @Test
    fun `an account the key can no longer open is unreadable`() = runTest(dispatcher) {
        store().save(account)
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertEquals(StoredAccountState.Unreadable, store(key = { otherKey }).load())
    }

    @Test
    fun `sealed content that is not an account is unreadable`() = runTest(dispatcher) {
        val sealed = SealedFile(file, { key }, MAGIC, 64 * 1024)
        for (content in listOf("not json", "[]", """{"format":99}""", """{"format":1,"server":"https://tv.example.com"}""")) {
            sealed.write(content.toByteArray())
            assertEquals(content, StoredAccountState.Unreadable, store().load())
        }
    }

    @Test
    fun `a source whose sign-in is no longer valid is left out, the rest kept`() = runTest(dispatcher) {
        val broken = account.copy(
            catalog = account.catalog!!.copy(
                sources = account.catalog!!.sources + CatalogSource(
                    "s3",
                    "Broken",
                    position = 2,
                    version = 1,
                    CatalogSource.Config.Xtream(XtreamAccount("not a server", "viewer", "pw")),
                ),
            ),
        )
        store().save(broken)

        val loaded = (store().load() as StoredAccountState.Available).account

        assertEquals(listOf("s1", "s2"), loaded.catalog!!.sources.map { it.id })
    }

    @Test
    fun `clearing signs the device out`() = runTest(dispatcher) {
        store().save(account)

        store().clear()

        assertFalse(file.exists())
        assertEquals(StoredAccountState.None, store().load())
    }

    @Test
    fun `the account's string form shows no secret`() {
        val text = StoredAccountState.Available(account).toString()

        for (secret in listOf("zt1_synthetic", "lists.example.com", "xtream.example.com", "s3cret")) {
            assertFalse(secret, text.contains(secret))
        }
    }

    private companion object {
        val MAGIC = byteArrayOf('Z'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), 1)
    }
}
