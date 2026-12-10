package tv.zumros.app.core.channels

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.zumros.app.core.playlist.SourceNames
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * One small text file per playlist source. A file of its own rather than DataStore: with
 * thousands of channels the record is too large to rewrite inside the settings on every edit.
 *
 * ```
 * ZUMROS-LINEUP 1
 * N <tab> number <tab> key
 * F <tab> key          (favorite)
 * H <tab> key          (hidden)
 * B <tab> E <tab> linked entry key <tab> key     (backup: another entry, percent-encoded)
 * B <tab> A <tab> typed address <tab> key        (backup: an address, percent-encoded)
 * ```
 * Keys never contain line breaks; a key is always the last field, so a tab inside one is kept.
 * Readers skip lines they don't know, so `B` lines didn't need a new format version.
 */
open class LineupStore(private val dir: File) {

    fun load(sourceId: String): LineupPrefs {
        val file = fileFor(sourceId)
        if (!file.isFile) return LineupPrefs()
        return try {
            file.bufferedReader().use { reader ->
                if (reader.readLine() != HEADER) return LineupPrefs()
                val numbers = HashMap<String, Int>()
                val favorites = HashSet<String>()
                val hidden = HashSet<String>()
                val backups = LinkedHashMap<String, MutableList<StreamBackup>>()
                var lines = 0
                while (lines++ < MAX_LINES) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("N\t") -> {
                            val parts = line.split('\t', limit = 3)
                            val number = parts.getOrNull(1)?.toIntOrNull()
                            val key = parts.getOrNull(2)
                            if (number != null && !key.isNullOrEmpty()) numbers[key] = number
                        }
                        line.startsWith("F\t") -> line.substring(2).takeIf { it.isNotEmpty() }?.let(favorites::add)
                        line.startsWith("H\t") -> line.substring(2).takeIf { it.isNotEmpty() }?.let(hidden::add)
                        line.startsWith("B\t") -> readBackup(line, backups)
                    }
                }
                LineupPrefs(numbers, favorites, hidden, backups)
            }
        } catch (e: IOException) {
            LineupPrefs()
        }
    }

    /** Best effort and atomic: a failed write leaves the previous file in place. */
    open fun save(sourceId: String, prefs: LineupPrefs) {
        val file = fileFor(sourceId)
        val temp = File(dir, file.name + ".tmp")
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return
            temp.bufferedWriter().use { out ->
                out.write(HEADER)
                out.write("\n")
                for ((key, number) in prefs.numbers) out.write("N\t$number\t$key\n")
                for (key in prefs.favorites) out.write("F\t$key\n")
                for (key in prefs.hidden) out.write("H\t$key\n")
                for ((key, list) in prefs.backups) {
                    for (backup in list) {
                        when (backup) {
                            is StreamBackup.Entry -> out.write("B\tE\t${encode(backup.key)}\t$key\n")
                            is StreamBackup.Address -> out.write("B\tA\t${encode(backup.url)}\t$key\n")
                        }
                    }
                }
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            temp.delete()
        }
    }

    private fun readBackup(line: String, into: MutableMap<String, MutableList<StreamBackup>>) {
        val parts = line.split('\t', limit = 4)
        if (parts.size < 4 || parts[3].isEmpty()) return
        val key = parts[3]
        val value = decode(parts[2]) ?: return
        val backup = when (parts[1]) {
            "E" -> value.takeIf { it.isNotEmpty() && it != key }?.let(StreamBackup::Entry)
            "A" -> StreamBackup.address(value)
            else -> null
        } ?: return
        val list = into.getOrPut(key) { ArrayList(1) }
        if (list.size < StreamBackup.MAX_PER_CHANNEL && backup !in list) list += backup
    }

    // The Charset overloads need API 33; the name overloads work everywhere.
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String): String? = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Hashed, so the file name doesn't reveal the playlist address or account name. */
    fun exists(sourceId: String): Boolean = fileFor(sourceId).isFile

    /** Deletes every source's lineup in this store's folder. */
    open fun deleteAll() {
        dir.listFiles()?.forEach { file -> if (file.isFile && file.name.startsWith(PREFIX)) file.delete() }
    }

    private fun fileFor(sourceId: String): File = File(dir, "$PREFIX${SourceNames.hash(sourceId)}.tsv")

    private companion object {
        const val PREFIX = "lineup-"
        const val HEADER = "ZUMROS-LINEUP 1"
        const val HASH_BYTES = 8
        const val MAX_LINES = 300_000
    }
}

/**
 * Saves lineups off the main thread. Edits arrive in bursts (a held remote key), so a save
 * waits for [saveDelayMs] of quiet and writes only the latest lineup. [scope] should outlive
 * the screen, so a pending save isn't lost when it closes.
 */
class LineupRepository(
    private val store: LineupStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val saveDelayMs: Long = DEFAULT_SAVE_DELAY_MS,
    /** Lineups kept before sources came from the account; read, never written or deleted. */
    private val legacy: LineupStore? = null,
) {
    private class PendingSave(val sourceId: String, val lineup: Lineup, val sequence: Long)

    private val writeLock = Mutex()
    private val nextSequence = AtomicLong()
    private val pendingSave = AtomicReference<PendingSave?>(null)
    private var pending: Job? = null

    /** Guarded by [writeLock]: the newest save written per source, so an older one never overwrites it. */
    private val writtenSequence = HashMap<String, Long>()

    /** Guarded by [writeLock]: saves queued before the last [deleteAll] are dropped. */
    private var deletedBelow = 0L

    /** [sourceId]'s lineup; a source with none yet starts from the one kept under [legacyId], if any. */
    suspend fun load(sourceId: String, legacyId: String? = null): LineupPrefs = withContext(io) {
        if (legacyId != null && legacy != null && !store.exists(sourceId)) legacy.load(legacyId) else store.load(sourceId)
    }

    /** Deletes every lineup in [store], for a sign-out; a pending save is dropped. */
    suspend fun deleteAll() {
        pending?.cancel()
        pending = null
        pendingSave.set(null)
        writeLock.withLock {
            withContext(io) { store.deleteAll() }
            // A save queued before this has a lower sequence, so it can no longer write.
            deletedBelow = nextSequence.get()
        }
    }

    /** Saves [lineup] once edits pause for the save delay. Call from one thread. */
    fun scheduleSave(sourceId: String, lineup: Lineup) {
        val save = PendingSave(sourceId, lineup, nextSequence.getAndIncrement())
        val previous = pendingSave.getAndSet(save)
        if (previous != null && previous.sourceId != sourceId) launchWrite(previous)
        pending?.cancel()
        pending = scope.launch(io) {
            delay(saveDelayMs)
            if (pendingSave.compareAndSet(save, null)) write(save)
        }
    }

    fun saveNow(sourceId: String, lineup: Lineup) {
        pending?.cancel()
        pending = null
        val previous = pendingSave.getAndSet(null)
        if (previous != null && previous.sourceId != sourceId) launchWrite(previous)
        launchWrite(PendingSave(sourceId, lineup, nextSequence.getAndIncrement()))
    }

    /** Writes a scheduled save at once, for example when the app leaves the screen. */
    fun flush() {
        pending?.cancel()
        pending = null
        pendingSave.getAndSet(null)?.let(::launchWrite)
    }

    private fun launchWrite(save: PendingSave) {
        scope.launch(io) { write(save) }
    }

    private suspend fun write(save: PendingSave) = writeLock.withLock {
        val written = writtenSequence[save.sourceId]
        if (save.sequence >= deletedBelow && (written == null || written < save.sequence)) {
            writtenSequence[save.sourceId] = save.sequence
            store.save(save.sourceId, save.lineup.toPrefs())
        }
    }

    companion object {
        const val DEFAULT_SAVE_DELAY_MS = 1_000L
    }
}
