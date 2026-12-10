package tv.zumros.app.core.sync

import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.int
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string

/** The last channel as synced: enough to find it again in the source's playlist on another device. */
data class SyncedChannel(val sourceId: String, val keyHash: String, val name: String, val number: Int)

/** The account-wide `settings` document (`docs/backend.md` §5). Each field merges on its own, newest first. */
data class SettingsDoc(
    val lastChannel: Stamp<SyncedChannel?>? = null,
    val activeSource: Stamp<String?>? = null,
) {
    fun merge(other: SettingsDoc) = SettingsDoc(
        lastChannel = LineupDoc.newer(lastChannel, other.lastChannel) { it?.let { c -> "${c.sourceId}|${c.keyHash}|${c.number}|${c.name}" }.orEmpty() },
        activeSource = LineupDoc.newer(activeSource, other.activeSource) { it.orEmpty() },
    )

    /** With [channel] as the last channel, unless it already is. */
    fun withLastChannel(channel: SyncedChannel?, at: Long): SettingsDoc =
        if (lastChannel?.value == channel) this else copy(lastChannel = Stamp(channel, LineupDoc.after(lastChannel?.at, at)))

    fun withActiveSource(id: String?, at: Long): SettingsDoc =
        if (activeSource?.value == id) this else copy(activeSource = Stamp(id, LineupDoc.after(activeSource?.at, at)))

    fun toJson(): Map<String, Any?> = mapOf(
        "schema" to SCHEMA,
        "lastChannel" to lastChannel?.let { stamp ->
            mapOf(
                "at" to stamp.at,
                "channel" to stamp.value?.let {
                    mapOf("sourceId" to it.sourceId, "key" to it.keyHash, "name" to it.name, "number" to it.number)
                },
            )
        },
        "activeSource" to activeSource?.let { mapOf("at" to it.at, "id" to it.value) },
    )

    companion object {
        const val SCHEMA = 1

        fun fromJson(json: Map<String, Any?>): SettingsDoc? {
            if (json.long("schema") != SCHEMA.toLong()) return null
            val last = json.obj("lastChannel")?.let { entry ->
                val at = entry.long("at") ?: return null
                val channel = entry.obj("channel")?.let {
                    SyncedChannel(
                        sourceId = it.string("sourceId") ?: return null,
                        keyHash = it.string("key") ?: return null,
                        name = it.string("name").orEmpty(),
                        number = it.int("number") ?: 0,
                    )
                }
                Stamp(channel, at)
            }
            val active = json.obj("activeSource")?.let { entry -> Stamp(entry.string("id"), entry.long("at") ?: return null) }
            return SettingsDoc(last, active)
        }

        internal fun parse(text: String): SettingsDoc? = Json.parse(text).asObject()?.let(::fromJson)
    }
}
