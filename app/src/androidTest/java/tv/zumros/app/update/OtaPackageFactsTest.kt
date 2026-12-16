package tv.zumros.app.update

import android.content.Intent
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.update.ManifestSignature
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateVerifier
import java.io.File

/**
 * What only a device can answer for the update checks: how the system describes the installed
 * app and a package file, and which files the installer is never handed. No test here opens
 * the installer or reaches the network.
 */
@RunWith(AndroidJUnit4::class)
class OtaPackageFactsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = OtaUpdateManager(context, OkHttpClient(), Dispatchers.IO)
    private val updates = File(context.cacheDir, "updates")
    private val created = mutableListOf<File>()

    @After
    fun removeFiles() {
        created.forEach { it.delete() }
        File(updates, "deeper").delete()
    }

    private fun file(directory: File, name: String): File {
        directory.mkdirs()
        return File(directory, name).apply { writeText("not a package") }.also(created::add)
    }

    @Test
    fun theInstalledAppIsDescribedWithItsOneSigner() {
        val facts = checkNotNull(manager.installedFacts())
        assertEquals(context.packageName, facts.packageName)
        assertTrue(facts.versionCode >= 1)
        assertNotNull(facts.versionName)
        assertEquals(1, facts.signers.size)
        assertTrue(facts.signers.single(), Regex("[a-f0-9]{64}").matches(facts.signers.single()))
    }

    /** The reading a downloaded update goes through, on the one package file a device surely has. */
    @Test
    fun theInstalledAppsOwnPackageFileIsDescribedAsTheInstalledApp() {
        assertEquals(manager.installedFacts(), manager.archiveFacts(File(context.packageCodePath)))
    }

    /**
     * The signer check alone, on this Android version: a package file signed with the installed
     * app's key passes every check against an older installation of the same app. A device that
     * cannot read a package file's signer would refuse every update here.
     */
    @Test
    fun aPackageFileSignedWithTheAppsKeyPassesTheChecksAgainstAnOlderInstallation() {
        val installed = checkNotNull(manager.installedFacts())
        val file = File(context.packageCodePath)
        val archive = manager.archiveFacts(file)
        assertEquals(installed.signers, archive?.signers)
        val name = checkNotNull(installed.versionName)
        val offer = UpdateOffer(
            tag = "v$name",
            versionCode = installed.versionCode,
            versionName = name,
            sha256 = UpdateVerifier.sha256(file),
            certificateSha256 = installed.signers.single(),
            apkUrl = "https://github.com/example-owner/example-app/releases/download/v$name/app-release.apk",
        )
        val older = installed.copy(versionCode = installed.versionCode - 1)
        assertNull(UpdateVerifier.refusal(offer, offer.sha256, archive, older))
    }

    @Test
    fun theInstalledAppsOneCertificateGivesTheKeyItsManifestsAreSignedWith() {
        val app = checkNotNull(manager.installedApp())
        assertEquals(checkNotNull(manager.installedFacts()).signers, app.signers)
        assertEquals(checkNotNull(manager.installedFacts()).versionCode, app.versionCode)
        assertNotNull("the installed app's certificate gives no key", app.releaseKey)
    }

    /**
     * The release workflow's signature (`tools/release/sign-manifest.sh`, openssl), checked with
     * this Android version's own crypto: the test key's certificate, then the manifest it signed.
     */
    @Test
    fun aManifestSignedAsTheReleaseWorkflowSignsItIsVerifiedOnThisAndroidVersion() {
        val key = checkNotNull(ManifestSignature.key(fixture("test-release.crt")))
        val manifest = String(fixture("update.json"), Charsets.UTF_8)
        val signature = String(fixture("update.json.sig"), Charsets.UTF_8)
        assertTrue(ManifestSignature.verifies(key, manifest, signature))
        assertFalse(ManifestSignature.verifies(key, manifest.replace("\"versionCode\": 2", "\"versionCode\": 3"), signature))
    }

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/update/$name")) { "fixture $name missing" }.use { it.readBytes() }

    @Test
    fun aFileThatIsNotAPackageIsDescribedAsNone() {
        assertNull(manager.archiveFacts(file(updates, "broken.apk")))
    }

    /** The installer answers the screen that opened it, and offers to open the new version once it is installed. */
    @Test
    fun aPackageInTheUpdateDirectoryIsHandedToTheInstallerToAnswerThisScreen() {
        val intent = checkNotNull(manager.installerIntent(file(updates, "zumros-2.apk")))
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("content", intent.data?.scheme)
        assertEquals("${context.packageName}.fileprovider", intent.data?.authority)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertFalse(intent.hasExtra(Intent.EXTRA_RETURN_RESULT))
    }

    @Test
    fun noOtherFileGetsAnInstallerRequest() {
        assertNull(manager.installerIntent(file(context.cacheDir, "outside.apk")))
        assertNull(manager.installerIntent(file(File(updates, "deeper"), "nested.apk")))
        assertNull(manager.installerIntent(File(updates, "../outside.apk")))
        assertNull(manager.installerIntent(File(updates, "absent.apk")))
    }

    @Test
    fun theInstallSettingIsAskedForThisAppBeforeTheListOfAllApps() {
        val (own, all) = manager.installPermissionIntents()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, own.action)
        assertEquals("package:${context.packageName}", own.dataString)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, all.action)
        assertNull(all.data)
    }

    /** The whole reading on a device: a real package, signed by the right key, but not newer than the app. */
    @Test
    fun aCopyOfTheInstalledPackageIsReadButNeverPassesAsAnUpdate() = runBlocking {
        val installed = checkNotNull(manager.installedFacts())
        updates.mkdirs()
        val copy = File(updates, "download.tmp").also(created::add)
        File(context.packageCodePath).copyTo(copy, overwrite = true)
        val name = checkNotNull(installed.versionName)
        val offer = UpdateOffer(
            tag = "v$name",
            versionCode = installed.versionCode,
            versionName = name,
            sha256 = UpdateVerifier.sha256(copy),
            certificateSha256 = installed.signers.single(),
            apkUrl = "https://github.com/example-owner/example-app/releases/download/v$name/app-release.apk",
        )
        assertNull(manager.verify(offer, copy))
        assertFalse(copy.exists())
    }
}
