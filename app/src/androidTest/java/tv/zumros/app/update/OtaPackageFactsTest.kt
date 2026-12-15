package tv.zumros.app.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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

    @Test
    fun aFileThatIsNotAPackageIsDescribedAsNone() {
        assertNull(manager.archiveFacts(file(updates, "broken.apk")))
    }

    @Test
    fun aFileOutsideTheUpdateDirectoryIsNotHandedToTheInstaller() {
        assertEquals(OtaUpdateManager.InstallRequest.UNAVAILABLE, manager.requestInstall(file(context.cacheDir, "outside.apk")))
        assertEquals(OtaUpdateManager.InstallRequest.UNAVAILABLE, manager.requestInstall(file(File(updates, "deeper"), "nested.apk")))
        assertEquals(OtaUpdateManager.InstallRequest.UNAVAILABLE, manager.requestInstall(File(updates, "../outside.apk")))
    }

    @Test
    fun aFileThatIsNotThereIsNotHandedToTheInstaller() {
        assertEquals(OtaUpdateManager.InstallRequest.UNAVAILABLE, manager.requestInstall(File(updates, "absent.apk")))
    }
}
