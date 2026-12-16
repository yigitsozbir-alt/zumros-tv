package tv.zumros.app.core.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What the system reads as packages: the installed app, and a file. */
internal interface PackageReader {
    fun installed(): ApkFacts?

    /** What [file] holds as a package, null when it holds none. */
    fun archive(file: File): ApkFacts?
}

/**
 * The app's own directory for updates. A package is downloaded into it, verified there and
 * handed to Android's installer only from there; nothing outside it is read as an update or
 * deleted.
 */
internal class UpdateDirectory(
    private val root: File,
    private val packages: PackageReader,
    private val io: CoroutineDispatcher,
) {
    /** Where a download lands before it is verified. */
    val download = File(root, DOWNLOAD_NAME)

    /** Whether [file] is a file directly in this directory. */
    fun holds(file: File): Boolean = try {
        file.isFile && file.canonicalFile.parentFile == root.canonicalFile
    } catch (_: IOException) {
        false
    }

    /**
     * [file] as the package of [offer], once it passed every check against the offer and the
     * installed app: a download is kept as its version's package, a kept package stays where it
     * is. A refused file is deleted; null when it is refused.
     */
    suspend fun verify(offer: UpdateOffer, file: File): File? = withContext(io) {
        if (!holds(file)) return@withContext null
        val target = File(root, "zumros-${offer.versionCode}.apk")
        val accepted = passes(offer, file) && (file.canonicalFile == target.canonicalFile || replace(target, file))
        if (!accepted) file.delete()
        target.takeIf { accepted }
    }

    /** Deletes everything in this directory but [keep]. */
    suspend fun cleanUp(keep: File?) {
        withContext(io) {
            val kept = keep?.canonicalFile
            root.listFiles()?.forEach { if (it.canonicalFile != kept) it.deleteRecursively() }
        }
    }

    private fun passes(offer: UpdateOffer, file: File): Boolean {
        val installed = packages.installed() ?: return false
        val sha256 = try {
            UpdateVerifier.sha256(file)
        } catch (_: IOException) {
            return false
        }
        return UpdateVerifier.refusal(offer, sha256, packages.archive(file), installed) == null
    }

    private fun replace(target: File, file: File): Boolean = (!target.exists() || target.delete()) && file.renameTo(target)

    private companion object {
        const val DOWNLOAD_NAME = "download.tmp"
    }
}
