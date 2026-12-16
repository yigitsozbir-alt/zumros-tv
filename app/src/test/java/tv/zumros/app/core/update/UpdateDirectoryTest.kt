package tv.zumros.app.core.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateDirectoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val certificate = "cd".repeat(32)
    private val content = "the package of version 2"

    private lateinit var root: File
    private lateinit var packages: FakePackages
    private lateinit var directory: UpdateDirectory

    private class FakePackages : PackageReader {
        var installed: ApkFacts? = null
        var archive: ApkFacts? = null
        val read = mutableListOf<File>()

        override fun installed() = installed

        override fun archive(file: File): ApkFacts? {
            read += file
            return archive
        }
    }

    @Before
    fun setUp() {
        root = File(folder.root, "updates")
        packages = FakePackages().apply {
            installed = ApkFacts("tv.zumros.app", 1, "0.1.0", setOf(certificate))
            archive = ApkFacts("tv.zumros.app", 2, "0.2.0", setOf(certificate))
        }
        directory = UpdateDirectory(root, packages, Dispatchers.Unconfined)
    }

    private fun write(file: File, text: String = content): File {
        file.parentFile?.mkdirs()
        file.writeText(text)
        return file
    }

    private fun offer(sha256: String = UpdateVerifier.sha256(write(File(folder.root, "reference"), content))) = UpdateOffer(
        tag = "v0.2.0",
        versionCode = 2,
        versionName = "0.2.0",
        sha256 = sha256,
        certificateSha256 = certificate,
        apkUrl = "https://github.com/example-owner/example-app/releases/download/v0.2.0/app-release.apk",
    )

    private val kept get() = File(root, "zumros-2.apk")

    @Test
    fun `a download lands in the directory`() {
        assertEquals(File(root, "download.tmp"), directory.download)
    }

    @Test
    fun `a download that passes is kept as its version's package`() = runTest {
        val offer = offer()
        write(directory.download)
        assertEquals(kept, directory.verify(offer, directory.download))
        assertEquals(content, kept.readText())
        assertFalse(directory.download.exists())
        assertEquals(listOf(directory.download), packages.read)
    }

    @Test
    fun `a kept package that still passes stays where it is`() = runTest {
        val offer = offer()
        write(kept)
        assertEquals(kept, directory.verify(offer, kept))
        assertEquals(content, kept.readText())
    }

    @Test
    fun `a package kept earlier for the same version is replaced`() = runTest {
        val offer = offer()
        write(kept, "an earlier download")
        write(directory.download)
        assertEquals(kept, directory.verify(offer, directory.download))
        assertEquals(content, kept.readText())
    }

    @Test
    fun `a file with another checksum is refused and deleted`() = runTest {
        val offer = offer(sha256 = "ab".repeat(32))
        write(directory.download)
        assertNull(directory.verify(offer, directory.download))
        assertFalse(directory.download.exists())
        assertFalse(kept.exists())
    }

    @Test
    fun `a file that is not a package is refused and deleted`() = runTest {
        val offer = offer()
        packages.archive = null
        write(directory.download)
        assertNull(directory.verify(offer, directory.download))
        assertFalse(directory.download.exists())
    }

    @Test
    fun `a package signed by another key is refused and deleted`() = runTest {
        val offer = offer()
        packages.archive = ApkFacts("tv.zumros.app", 2, "0.2.0", setOf("ef".repeat(32)))
        write(directory.download)
        assertNull(directory.verify(offer, directory.download))
        assertFalse(directory.download.exists())
    }

    @Test
    fun `a kept package that is no longer newer than the app is refused and deleted`() = runTest {
        val offer = offer()
        write(kept)
        packages.installed = ApkFacts("tv.zumros.app", 2, "0.2.0", setOf(certificate))
        assertNull(directory.verify(offer, kept))
        assertFalse(kept.exists())
    }

    @Test
    fun `nothing passes while the installed app cannot be read`() = runTest {
        val offer = offer()
        packages.installed = null
        write(directory.download)
        assertNull(directory.verify(offer, directory.download))
        assertFalse(directory.download.exists())
    }

    @Test
    fun `a file outside the directory is neither read nor deleted`() = runTest {
        val offer = offer()
        val outside = write(File(folder.root, "outside.apk"))
        val nested = write(File(root, "deeper/nested.apk"))
        assertNull(directory.verify(offer, outside))
        assertNull(directory.verify(offer, nested))
        assertNull(directory.verify(offer, File(root, "../outside.apk")))
        assertTrue(outside.exists())
        assertTrue(nested.exists())
        assertTrue(packages.read.isEmpty())
    }

    @Test
    fun `a file that is not there is refused`() = runTest {
        assertNull(directory.verify(offer(), directory.download))
        assertTrue(packages.read.isEmpty())
    }

    @Test
    fun `the directory holds only its own files`() {
        val own = write(File(root, "zumros-2.apk"))
        assertTrue(directory.holds(own))
        assertTrue(directory.holds(File(root, "../updates/zumros-2.apk")))
        assertFalse(directory.holds(write(File(folder.root, "outside.apk"))))
        assertFalse(directory.holds(write(File(root, "deeper/nested.apk"))))
        assertFalse(directory.holds(File(root, "absent.apk")))
        assertFalse(directory.holds(File(root, "deeper")))
    }

    @Test
    fun `clean up removes everything but the package to keep`() = runTest {
        write(directory.download)
        write(File(root, "download.tmp.part"))
        write(File(root, "zumros-1.apk"))
        write(kept)
        write(File(root, "deeper/nested.apk"))
        val outside = write(File(folder.root, "outside.apk"))

        directory.cleanUp(keep = kept)
        assertEquals(listOf("zumros-2.apk"), root.list()?.toList())
        assertTrue(outside.exists())

        directory.cleanUp(keep = null)
        assertEquals(emptyList<String>(), root.list()?.toList())
        assertTrue(outside.exists())
    }

    @Test
    fun `clean up of a directory not made yet does nothing`() = runTest {
        directory.cleanUp(keep = null)
        assertFalse(root.exists())
    }
}
