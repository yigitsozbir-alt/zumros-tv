package tv.zumros.app.core.sync

import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.bool
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.playlist.SourceNames
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A synced document as this device last knew it: the server revision it builds on, whether it
 * holds local edits the server hasn't got, and the document itself. Not secret (channel keys
 * are hashed), so plain files. Blocking: call from an I/O dispatcher.
 */
data class SyncState(val rev: Long?, val dirty: Boolean, val doc: Map<String, Any?>)

class SyncStateStore(private val dir: File) {

    fun load(name: String): SyncState? {
        val file = fileFor(name)
        if (!file.isFile || file.length() > MAX_BYTES) return null
        return try {
            val json = Json.parse(file.readText(), maxMembers = MAX_MEMBERS).asObject() ?: return null
            SyncState(json.long("rev"), json.bool("dirty") == true, json.obj("doc") ?: return null)
        } catch (e: IOException) {
            null
        } catch (e: JsonFormatException) {
            null
        }
    }

    fun save(name: String, state: SyncState) {
        val file = fileFor(name)
        val temp = File(file.path + ".tmp")
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return
            temp.writeText(Json.write(mapOf("rev" to state.rev, "dirty" to state.dirty, "doc" to state.doc)))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            temp.delete()
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun fileFor(name: String) = File(dir, "sync-${SourceNames.hash(name)}.json")

    private companion object {
        const val MAX_BYTES = 4L * 1024 * 1024
        const val MAX_MEMBERS = 200_000
    }
}
