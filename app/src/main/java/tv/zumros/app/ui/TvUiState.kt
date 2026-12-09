package tv.zumros.app.ui

import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.CategoryCount
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.PlaylistError

enum class Overlay { NONE, CHANNEL_LIST, IMPORT }

/** Which form the import screen shows. */
enum class SourceForm { PLAYLIST_URL, XTREAM }

data class XtreamFields(
    val server: String = "",
    val username: String = "",
    val password: String = "",
) {
    override fun toString(): String = "XtreamFields(<redacted>)"
}

/** An edit in progress on one channel of the list. */
sealed interface ChannelEditor {
    val key: String

    data class Options(override val key: String) : ChannelEditor

    /** Up and Down move the channel through the list until OK or Back. */
    data class Moving(override val key: String) : ChannelEditor

    data class Numbering(override val key: String, val text: String = "", val invalid: Boolean = false) : ChannelEditor

    /** Asks before custom numbers and order are replaced by the playlist's own. */
    data class ConfirmReset(override val key: String) : ChannelEditor

    /**
     * The channel's backup streams. [suggestions] are keys of entries that may be the same
     * channel, for the user to confirm; null while they are looked for.
     */
    data class Backups(override val key: String, val suggestions: List<String>? = null) : ChannelEditor

    data class BackupAddress(
        override val key: String,
        val text: String = "",
        val error: BackupAddressError? = null,
    ) : ChannelEditor {
        // The address can carry a token.
        override fun toString(): String = "BackupAddress(key=$key, text=<redacted>, error=$error)"
    }
}

enum class BackupAddressError {
    /** Not a complete http or https address. */
    INVALID,

    /** It holds the Xtream sign-in, which is kept only in the encrypted account file. */
    CONTAINS_SIGN_IN,

    /** The channel already has the most backups allowed. */
    FULL,
}

/**
 * What the channel list shows. [lineup] and [rows] are immutable snapshots, replaced on every
 * change, so the list can compare them by identity.
 */
data class ChannelGuide(
    val lineup: Lineup? = null,
    val categories: List<CategoryCount> = emptyList(),
    val category: Category = Category.All,
    val searching: Boolean = false,
    val query: String = "",
    val rows: ChannelView? = null,
    val editor: ChannelEditor? = null,
    /** The panel beside the sidebar that lists the categories and holds Refresh and Change playlist. */
    val categoriesOpen: Boolean = false,
) {
    /** No search, editor or panel open: how the list opens, and how a chosen category shows. */
    fun closed(): ChannelGuide = copy(searching = false, query = "", editor = null, categoriesOpen = false)
}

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
    /** The name of the channel that was playing and is no longer in the playlist; nothing plays in its place. */
    val missingChannel: String? = null,
) {
    fun withoutMissingChannel(): PlaylistNotice? = copy(missingChannel = null).takeIf { it != PlaylistNotice() }
}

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
    val sourceForm: SourceForm = SourceForm.PLAYLIST_URL,
    val xtream: XtreamFields = XtreamFields(),
    val guide: ChannelGuide = ChannelGuide(),
    /** A user-requested refresh of the current source is running. */
    val refreshing: Boolean = false,
    /** The current source can be downloaded again (it is not the built-in test channels). */
    val canRefresh: Boolean = false,
    val notice: PlaylistNotice? = null,
    val testMode: Boolean = false,
    val testModeAvailable: Boolean = false,
) {
    val hasPlaylist: Boolean get() = channels.isNotEmpty()

    /** False where Back leaves the app: on the first-run import screen, and in the channel list with nothing playing. */
    val canGoBack: Boolean
        get() = when (overlay) {
            Overlay.CHANNEL_LIST -> playingKey != null || guide.editor != null || guide.searching || guide.categoriesOpen
            Overlay.IMPORT -> hasPlaylist
            Overlay.NONE -> false
        }

    val playbackError get() = (playback.status as? PlaybackStatus.Failed)?.error

    val showBanner: Boolean
        get() = overlay == Overlay.NONE && tuned != null && playbackError == null &&
            (bannerVisible || playback.status == PlaybackStatus.Preparing)
}
