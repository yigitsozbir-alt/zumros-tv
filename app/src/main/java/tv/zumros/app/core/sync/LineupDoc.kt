package tv.zumros.app.core.sync

import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.bool
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import java.security.MessageDigest
import java.util.Base64

/** A value and the time it was set, on the server's clock as the device measured it. */
data class Stamp<T>(val value: T, val at: Long)

/**
 * Channel keys leave the device only hashed: an M3U channel's key is its stream address, which
 * may carry the provider's token. 96 bits keep collisions out of reach for any playlist.
 */
object SyncKeys {
    fun hash(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(("zumros-key:$key").toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.copyOf(HASH_BYTES))
    }

    private const val HASH_BYTES = 12
}

/** Finds the channel key behind a hash among the keys this device knows. */
class KeyResolver(keys: Iterable<String>) {
    private val byHash = HashMap<String, String>()

    init {
        keys.forEach { byHash[SyncKeys.hash(it)] = it }
    }

    fun keyOf(hash: String): String? = byHash[hash]

    companion object {
        /** Every key in [prefs], typed backup addresses aside, plus [channelKeys]. */
        fun of(channelKeys: Iterable<String>, prefs: LineupPrefs): KeyResolver = KeyResolver(
            sequence {
                yieldAll(channelKeys)
                yieldAll(prefs.numbers.keys)
                yieldAll(prefs.favorites)
                yieldAll(prefs.hidden)
                prefs.backups.forEach { (key, list) ->
                    yield(key)
                    list.forEach { if (it is StreamBackup.Entry) yield(it.key) }
                }
            }.asIterable(),
        )
    }
}

/**
 * One source's lineup as synced (`docs/backend.md` §5), keyed by [SyncKeys] hashes. A state
 * that merges entry by entry, newest first, so devices agree whatever order edits arrive in.
 * Typed backup addresses stay on the device that added them: they can hold a token.
 */
data class LineupDoc(
    /** Null until a device customises numbers; an empty map means the playlist's own numbers again. */
    val numbering: Stamp<Map<String, Int>>? = null,
    val favorites: Map<String, Stamp<Boolean>> = emptyMap(),
    val hidden: Map<String, Stamp<Boolean>> = emptyMap(),
    /** Linked playlist entries per channel, in order. An empty list is a removal. */
    val backups: Map<String, Stamp<List<String>>> = emptyMap(),
) {
    fun merge(other: LineupDoc): LineupDoc = LineupDoc(
        numbering = newer(numbering, other.numbering) { Json.write(it.toSortedMap()) },
        favorites = mergeEntries(favorites, other.favorites) { it.toString() },
        hidden = mergeEntries(hidden, other.hidden) { it.toString() },
        backups = mergeEntries(backups, other.backups) { Json.write(it) },
    )

    /** The lineup this document describes, with [local]'s device-only parts kept. */
    fun toPrefs(local: LineupPrefs, resolver: KeyResolver): LineupPrefs {
        val numbers = numbering?.value?.entries?.mapNotNull { (hash, number) -> resolver.keyOf(hash)?.let { it to number } }
            ?.toMap().orEmpty()
        val backups = LinkedHashMap<String, List<StreamBackup>>()
        this.backups.forEach { (hash, stamp) ->
            val key = resolver.keyOf(hash) ?: return@forEach
            val entries = stamp.value.mapNotNull { resolver.keyOf(it) }.map { StreamBackup.Entry(it) }
            if (entries.isNotEmpty()) backups[key] = entries
        }
        local.backups.forEach { (key, list) ->
            val addresses = list.filterIsInstance<StreamBackup.Address>()
            if (addresses.isNotEmpty()) {
                backups[key] = (backups[key].orEmpty() + addresses).take(StreamBackup.MAX_PER_CHANNEL)
            }
        }
        return LineupPrefs(
            numbers = numbers,
            favorites = resolvedOn(favorites, resolver),
            hidden = resolvedOn(hidden, resolver),
            backups = backups,
        )
    }

    /**
     * This document with every way [local] differs from it recorded as an edit made at [at].
     * Each changed entry is stamped after the one it replaces, so a local edit always wins
     * over the value it was made on, even with a clock behind the server's. Entries this
     * device can't resolve are left alone.
     */
    fun record(local: LineupPrefs, resolver: KeyResolver, at: Long): LineupDoc {
        val view = toPrefs(local, resolver)
        val numbering = if (view.numbers != local.numbers) {
            Stamp(local.numbers.mapKeys { SyncKeys.hash(it.key) }, after(numbering?.at, at))
        } else {
            numbering
        }
        val backups = HashMap(backups)
        (local.backups.keys + view.backups.keys).forEach { key ->
            val mine = local.backups[key].orEmpty().filterIsInstance<StreamBackup.Entry>().map { it.key }
            val synced = view.backups[key].orEmpty().filterIsInstance<StreamBackup.Entry>().map { it.key }
            if (mine != synced) {
                val hash = SyncKeys.hash(key)
                backups[hash] = Stamp(mine.map(SyncKeys::hash), after(backups[hash]?.at, at))
            }
        }
        return LineupDoc(
            numbering = numbering,
            favorites = recordFlags(favorites, view.favorites, local.favorites, at),
            hidden = recordFlags(hidden, view.hidden, local.hidden, at),
            backups = backups,
        )
    }

    fun toJson(): Map<String, Any?> = mapOf(
        "schema" to SCHEMA,
        "numbering" to numbering?.let { mapOf("at" to it.at, "numbers" to it.value) },
        "favorites" to flagsJson(favorites),
        "hidden" to flagsJson(hidden),
        "backups" to backups.mapValues { (_, stamp) -> mapOf("at" to stamp.at, "list" to stamp.value.map { mapOf("entry" to it) }) },
    )

    companion object {
        const val SCHEMA = 1

        /** Null for a document this version can't read: a newer schema, or a damaged one. */
        fun fromJson(json: Map<String, Any?>): LineupDoc? {
            if (json.long("schema") != SCHEMA.toLong()) return null
            val numbering = json.obj("numbering")?.let { numbering ->
                val at = numbering.long("at") ?: return null
                val numbers = numbering.obj("numbers")?.entries?.mapNotNull { (hash, value) ->
                    (value as? String)?.toIntOrNull()?.let { hash to it }
                }?.toMap() ?: return null
                Stamp(numbers, at)
            }
            val backups = json.obj("backups")?.entries?.mapNotNull { (hash, value) ->
                val entry = value.asObject() ?: return@mapNotNull null
                val at = entry.long("at") ?: return@mapNotNull null
                val list = entry.list("list")?.mapNotNull { it.asObject()?.get("entry") as? String } ?: return@mapNotNull null
                hash to Stamp(list, at)
            }?.toMap().orEmpty()
            return LineupDoc(numbering, flagsOf(json.obj("favorites")), flagsOf(json.obj("hidden")), backups)
        }

        private fun flagsOf(json: Map<String, Any?>?): Map<String, Stamp<Boolean>> =
            json?.entries?.mapNotNull { (hash, value) ->
                val entry = value.asObject() ?: return@mapNotNull null
                val on = entry.bool("on") ?: return@mapNotNull null
                val at = entry.long("at") ?: return@mapNotNull null
                hash to Stamp(on, at)
            }?.toMap().orEmpty()

        private fun flagsJson(flags: Map<String, Stamp<Boolean>>) =
            flags.mapValues { (_, stamp) -> mapOf("on" to stamp.value, "at" to stamp.at) }

        private fun resolvedOn(flags: Map<String, Stamp<Boolean>>, resolver: KeyResolver): Set<String> =
            flags.entries.mapNotNullTo(HashSet()) { (hash, stamp) -> if (stamp.value) resolver.keyOf(hash) else null }

        private fun recordFlags(
            flags: Map<String, Stamp<Boolean>>,
            synced: Set<String>,
            mine: Set<String>,
            at: Long,
        ): Map<String, Stamp<Boolean>> {
            if (synced == mine) return flags
            val updated = HashMap(flags)
            for (key in mine) {
                if (key !in synced) SyncKeys.hash(key).let { updated[it] = Stamp(true, after(flags[it]?.at, at)) }
            }
            for (key in synced) {
                if (key !in mine) SyncKeys.hash(key).let { updated[it] = Stamp(false, after(flags[it]?.at, at)) }
            }
            return updated
        }

        internal fun after(previous: Long?, at: Long): Long = if (previous != null && previous >= at) previous + 1 else at

        /** The later stamp; for equal times, the value whose canonical text sorts later, so the merge is symmetric. */
        internal fun <T> newer(a: Stamp<T>?, b: Stamp<T>?, canonical: (T) -> String): Stamp<T>? = when {
            a == null -> b
            b == null -> a
            a.at != b.at -> if (a.at > b.at) a else b
            else -> if (canonical(a.value) >= canonical(b.value)) a else b
        }

        private fun <T> mergeEntries(
            a: Map<String, Stamp<T>>,
            b: Map<String, Stamp<T>>,
            canonical: (T) -> String,
        ): Map<String, Stamp<T>> {
            if (b.isEmpty()) return a
            if (a.isEmpty()) return b
            val merged = HashMap(a)
            b.forEach { (key, stamp) -> merged[key] = requireNotNull(newer(merged[key], stamp, canonical)) }
            return merged
        }
    }
}
