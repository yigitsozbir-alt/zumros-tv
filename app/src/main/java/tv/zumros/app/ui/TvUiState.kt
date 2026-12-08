package tv.zumros.app.ui

import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.PlaylistError

enum class Overlay { NONE, CHANNEL_LIST, IMPORT }

sealed interface ImportStatus {
    data object Idle : ImportStatus
    data object Loading : ImportStatus
    data class Failed(val error: PlaylistError) : ImportStatus
}

/** The channel the banner shows: during zapping it runs ahead of the one playing. */
data class TunedChannel(
    val key: String,
    val number: Int,
    val name: String,
    val group: String?,
)

data class PlaylistNotice(
    val skippedEntries: Int = 0,
    val truncated: Boolean = false,
    val refreshFailed: Boolean = false,
)

data class TvUiState(
    val startupComplete: Boolean = false,
    val channels: List<Channel> = emptyList(),
    val tuned: TunedChannel? = null,
    val playingKey: String? = null,
    val playback: PlaybackState = PlaybackState(),
    val bannerVisible: Boolean = false,
    val overlay: Overlay = Overlay.NONE,
    val playlistUrl: String = "",
    val importUrl: String = "",
    val importStatus: ImportStatus = ImportStatus.Idle,
    val notice: PlaylistNotice? = null,
    val testMode: Boolean = false,
    val testModeAvailable: Boolean = false,
) {
    val hasPlaylist: Boolean get() = channels.isNotEmpty()

    val canGoBack: Boolean
        get() = overlay == Overlay.CHANNEL_LIST || (overlay == Overlay.IMPORT && hasPlaylist)

    val playbackError get() = (playback.status as? PlaybackStatus.Failed)?.error

    val showBanner: Boolean
        get() = overlay == Overlay.NONE && tuned != null && playbackError == null &&
            (bannerVisible || playback.status == PlaybackStatus.Preparing)
}
