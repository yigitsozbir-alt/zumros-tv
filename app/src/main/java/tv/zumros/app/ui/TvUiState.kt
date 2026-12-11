package tv.zumros.app.ui

import tv.zumros.app.core.account.SignInError
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.CategoryCount
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.data.settings.ViewerPrefs

enum class Overlay { NONE, CHANNEL_LIST, SIGN_IN, SOURCES, SETTINGS }

enum class SignInMode { PASSWORD, CODE }

sealed interface SignInStatus {
    data object Idle : SignInStatus
    data object Loading : SignInStatus
    data class Failed(val error: SignInError, val retryAfterSeconds: Long? = null) : SignInStatus
}

/**
 * A build that signs in only by pairing (the release build): the TV shows a code, the
 * administrator approves it in the panel, and nothing is typed on the TV.
 */
sealed interface PairingStatus {
    data object Starting : PairingStatus
    data class Waiting(val code: String) : PairingStatus

    /** The code was not approved in time: a new one is one press away, or the next start. */
    data object Expired : PairingStatus
    data class Failed(val error: SignInError, val retryAfterSeconds: Long? = null) : PairingStatus
}

data class SignInForm(
    val mode: SignInMode = SignInMode.PASSWORD,
    val server: String = "",
    /** False when the build names its server: the field is not shown. */
    val serverEditable: Boolean = true,
    val username: String = "",
    val password: String = "",
    val code: String = "",
    /** The password is shown as typed instead of as dots. */
    val passwordVisible: Boolean = false,
    /** Remember me: off, the next start of the app asks to sign in again. */
    val remember: Boolean = true,
    val status: SignInStatus = SignInStatus.Idle,
    /** The server ended this device's session: revoked, or its account disabled. */
    val signedOutByServer: Boolean = false,
) {
    override fun toString(): String =
        "SignInForm(mode=$mode, status=$status, remember=$remember, password=<redacted>, code=<redacted>)"

    /** An empty form for the next sign-in, keeping the server and the Remember me choice. */
    fun cleared(signedOutByServer: Boolean = false): SignInForm =
        SignInForm(server = server, serverEditable = serverEditable, remember = remember, signedOutByServer = signedOutByServer)
}

data class AccountInfo(val displayName: String, val username: String, val admin: Boolean)

data class SourceItem(val id: String, val name: String)

/** Why the sources screen is shown, when it is not just opened to switch source. */
sealed interface SourceStatus {
    /** The chosen source's channels are being downloaded, or the catalog is being checked. */
    data object Loading : SourceStatus

    /** No source is shared with this account yet. */
    data object Empty : SourceStatus

    data class Failed(val error: PlaylistError) : SourceStatus

    /** The source that was playing is no longer available to this account; [name] if this device still knows it. */
    data class Removed(val name: String?) : SourceStatus
}

/** A one-time code to sign in another device, such as a TV, to this account. */
sealed interface DeviceCode {
    data object Loading : DeviceCode
    data class Shown(val code: String, val expiresAt: Long) : DeviceCode {
        override fun toString(): String = "Shown(code=<redacted>, expiresAt=$expiresAt)"
    }
    data object Failed : DeviceCode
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

    /** What the app knows about the channel. Never its address, which can carry a sign-in. */
    data class Info(override val key: String) : ChannelEditor
}

enum class BackupAddressError {
    /** Not a complete http or https address. */
    INVALID,

    /** It holds the Xtream sign-in, which is kept only in the encrypted account file. */
    CONTAINS_SIGN_IN,

    /** The channel already has the most backups allowed. */
    FULL,
}

enum class SettingsSection { DISPLAY, PLAYBACK, APP, DEVICE, DIAGNOSTICS }

/** A video decoder of this device, as the platform describes it. */
data class DecoderFact(
    val codec: String,
    val name: String,
    val maxWidth: Int?,
    val maxHeight: Int?,
    /** Null where the platform cannot tell (before Android 10). */
    val hardware: Boolean?,
)

/** The display mode in use: its size in pixels and its refresh rate in hertz. */
data class DisplayFact(val width: Int, val height: Int, val refreshRate: Float)

/**
 * What the device says about itself, for the Settings screen: the facts CLAUDE.md asks to be
 * read on the target device, readable from the sofa without a computer.
 */
data class DeviceFacts(
    val model: String,
    val android: String,
    val apiLevel: Int,
    val totalRamMb: Long?,
    val memoryClassMb: Int,
    val lowRam: Boolean,
    val display: DisplayFact?,
    val densityDpi: Int,
    val videoDecoders: List<DecoderFact>,
    val appVersion: String,
)

/** The Settings screen: the section shown and what only it needs. Read when the screen opens. */
data class SettingsUi(
    val section: SettingsSection = SettingsSection.DISPLAY,
    val device: DeviceFacts? = null,
    /** The account server's host name; never its path or query. */
    val serverHost: String? = null,
    val playlistUpdatedAtMs: Long? = null,
    /** Shown again after the sources screen it opened: focus returns to the row that opened it. */
    val returnedFromSources: Boolean = false,
)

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
    /** The channel panel shows the categories in place of the channels. */
    val categoriesOpen: Boolean = false,
) {
    /** No search, editor or panel open: how the list opens, and how a chosen category shows. */
    fun closed(): ChannelGuide = copy(searching = false, query = "", editor = null, categoriesOpen = false)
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
    val signIn: SignInForm = SignInForm(),
    val account: AccountInfo? = null,
    /** The display name to welcome, after sign-in and at each start with a saved account, until shown. */
    val welcome: String? = null,
    val sources: List<SourceItem> = emptyList(),
    val activeSourceId: String? = null,
    val sourceStatus: SourceStatus? = null,
    val deviceCode: DeviceCode? = null,
    val guide: ChannelGuide = ChannelGuide(),
    /** A user-requested refresh of the current source is running. */
    val refreshing: Boolean = false,
    /** The current source can be downloaded again (it is not the built-in test channels). */
    val canRefresh: Boolean = false,
    val notice: PlaylistNotice? = null,
    val testMode: Boolean = false,
    val testModeAvailable: Boolean = false,
    /** False when the device has no network at all. */
    val online: Boolean = true,
    /** True in builds that pair instead of showing the password form; [pairing] is then the sign-in screen's state. */
    val pairingOnly: Boolean = false,
    val pairing: PairingStatus? = null,
    /** The viewer's choices on this device: the picture's shape, the banner's time, the buffer profile. */
    val viewer: ViewerPrefs = ViewerPrefs(),
    val settings: SettingsUi = SettingsUi(),
) {
    val hasPlaylist: Boolean get() = channels.isNotEmpty()

    /** False where Back leaves the app: signing in, sources with no channels to go back to, the list with nothing playing. */
    val canGoBack: Boolean
        get() = when (overlay) {
            Overlay.CHANNEL_LIST -> playingKey != null || guide.editor != null || guide.searching || guide.categoriesOpen
            Overlay.SOURCES -> hasPlaylist && (sourceStatus == null || sourceStatus is SourceStatus.Loading)
            // Only the debug test channels play without an account.
            Overlay.SIGN_IN -> hasPlaylist
            Overlay.SETTINGS -> true
            Overlay.NONE -> false
        }

    val playbackError get() = (playback.status as? PlaybackStatus.Failed)?.error

    /**
     * Offline with nothing to watch: the connection screen replaces a sign-in or a source
     * that cannot work without the network. Channels that play stay on screen.
     */
    val showConnectionProblem: Boolean
        get() = !online && startupComplete && when (overlay) {
            Overlay.SIGN_IN -> pairingOnly || signIn.status !is SignInStatus.Loading
            Overlay.SOURCES -> !hasPlaylist && sourceStatus !is SourceStatus.Empty
            Overlay.NONE, Overlay.CHANNEL_LIST, Overlay.SETTINGS -> false
        }

    val showBanner: Boolean
        get() = overlay == Overlay.NONE && tuned != null && playbackError == null &&
            (bannerVisible || playback.status == PlaybackStatus.Preparing)
}
