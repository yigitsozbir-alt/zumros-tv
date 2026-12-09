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

/** Where the cached playlist came from. */
enum class SourceKind {
    M3U_URL,

    /** The account in the encrypted credential store; never in settings. */
    XTREAM,
}

data class Settings(
    val source: SourceKind? = null,
    /** The last imported playlist URL; kept after an Xtream sign-in so the form can offer it again. */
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

    /** The playlist now comes from the saved Xtream account. Also leaves test mode. */
    suspend fun setXtreamSource(updatedAtMs: Long)

    suspend fun enterTestMode()

    /** Called once the channel has played, so a channel that never played is never saved. */
    suspend fun setLastChannel(channel: LastChannel)

    /** The saved channel is gone from its playlist; the next start resumes nothing. */
    suspend fun clearLastChannel()

    suspend fun setBandwidthEstimate(bitsPerSecond: Long)
}
