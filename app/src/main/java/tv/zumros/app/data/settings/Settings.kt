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
    /** The catalog source it belongs to; null for the debug test channels. */
    val sourceId: String? = null,
)

data class Settings(
    /** The catalog source the channels come from. Its address and credentials are only in the encrypted account. */
    val activeSourceId: String? = null,
    val playlistUpdatedAtMs: Long? = null,
    val testMode: Boolean = false,
    val lastChannel: LastChannel? = null,
    val bandwidthEstimateBps: Long? = null,
    /** The server address last typed on the sign-in screen; not secret. */
    val server: String? = null,
    /** Remember me: false signs the device out at the next start of the app. */
    val rememberSession: Boolean = true,
)

/** Writes are best effort: a failed write keeps the previous value and never throws. */
interface SettingsStore {
    suspend fun load(): Settings

    /** The channels now come from catalog source [id]. Also leaves test mode. */
    suspend fun setActiveSource(id: String, updatedAtMs: Long)

    /** The active source's playlist was downloaded again. */
    suspend fun setPlaylistUpdated(updatedAtMs: Long)

    suspend fun enterTestMode()

    /** Called once the channel has played, so a channel that never played is never saved. */
    suspend fun setLastChannel(channel: LastChannel)

    /** The saved channel is gone from its playlist; the next start resumes nothing. */
    suspend fun clearLastChannel()

    suspend fun setBandwidthEstimate(bitsPerSecond: Long)

    suspend fun setServer(address: String)

    suspend fun setRememberSession(remember: Boolean)

    /** Signed out: forget the source, its last channel and test mode. The server address and Remember me stay. */
    suspend fun clearAccountData()
}
