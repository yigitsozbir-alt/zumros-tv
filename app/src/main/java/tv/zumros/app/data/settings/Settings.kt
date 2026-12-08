package tv.zumros.app.data.settings

/** Enough to resume a channel at launch before the playlist has been parsed. */
data class LastChannel(
    val key: String,
    val number: Int,
    val name: String,
    val group: String?,
    val streamUrl: String,
    val userAgent: String?,
    val referrer: String?,
    val drmProtected: Boolean,
)

data class Settings(
    val playlistUrl: String? = null,
    val playlistUpdatedAtMs: Long? = null,
    val testMode: Boolean = false,
    val lastChannel: LastChannel? = null,
    val bandwidthEstimateBps: Long? = null,
)

/** Writes are best effort: a failed write keeps the previous value and never throws. */
interface SettingsStore {
    suspend fun load(): Settings

    /** Also leaves test mode. */
    suspend fun setPlaylist(url: String, updatedAtMs: Long)

    suspend fun enterTestMode()

    suspend fun setLastChannel(channel: LastChannel)

    suspend fun setBandwidthEstimate(bitsPerSecond: Long)
}
