package tv.zumros.app.data.settings

import tv.zumros.app.core.playback.BufferProfile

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
    /** The broadcaster's token service, for a channel whose address it signs. Never a signed address. */
    val tokenUrl: String? = null,
)

/** How the picture fills the screen when its shape differs from the screen's. */
enum class AspectMode {
    /** The whole picture, with bars where it does not reach. */
    FIT,

    /** The screen filled, the picture cropped where it overflows. */
    FILL,

    /** The screen filled without cropping, the picture stretched. */
    STRETCH,
}

/**
 * The viewer's own choices on this device, made in Settings. They belong to the device, not
 * to the account: signing out keeps them.
 */
data class ViewerPrefs(
    val aspectMode: AspectMode = AspectMode.FIT,
    /** How long the channel banner stays after a channel change; one of [BANNER_SECONDS]. */
    val bannerSeconds: Int = DEFAULT_BANNER_SECONDS,
    /** Applied when the player is next created. Candidates to compare on the device, like the profiles. */
    val bufferProfile: BufferProfile = BufferProfile.BALANCED,
    /** The logo and the clock stay over the playing picture; otherwise they come and go with the banner. */
    val clockAlways: Boolean = false,
) {
    companion object {
        val BANNER_SECONDS = listOf(3, 5, 8, 12)
        const val DEFAULT_BANNER_SECONDS = 5
    }
}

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
    val viewer: ViewerPrefs = ViewerPrefs(),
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

    suspend fun setViewerPrefs(prefs: ViewerPrefs)

    /** Signed out: forget the source, its last channel and test mode. The server address, Remember me and the viewer's choices stay. */
    suspend fun clearAccountData()
}
