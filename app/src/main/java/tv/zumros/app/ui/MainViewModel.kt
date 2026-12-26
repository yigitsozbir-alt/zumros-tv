package tv.zumros.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.zumros.app.core.account.Account
import tv.zumros.app.core.account.AccountService
import tv.zumros.app.core.account.CatalogRefresh
import tv.zumros.app.core.account.DocSync
import tv.zumros.app.core.account.PairingCheck
import tv.zumros.app.core.account.PairingStart
import tv.zumros.app.core.account.PairingTicket
import tv.zumros.app.core.account.SignInError
import tv.zumros.app.core.account.SignInResult
import tv.zumros.app.core.account.SourceLocal
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.ChannelZapper
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackRequest
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlayerController
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playback.StreamAlternative
import tv.zumros.app.core.playback.StreamSigner
import tv.zumros.app.core.playback.StreamType
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.playlist.PlaylistLoad
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.core.remote.HistoryEntry
import tv.zumros.app.core.remote.NetworkMonitor
import tv.zumros.app.core.remote.Role
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.SettingsDoc
import tv.zumros.app.core.sync.Stamp
import tv.zumros.app.core.sync.SyncKeys
import tv.zumros.app.core.sync.SyncedChannel
import tv.zumros.app.core.sync.rebase
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomChannels
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamPlaylist
import tv.zumros.app.data.settings.AspectMode
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.SettingsStore
import tv.zumros.app.data.settings.ViewerPrefs
import tv.zumros.app.ui.watch.RoomPlayer
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException

interface TvActions {
    fun onChannelStep(delta: Int)
    fun onChannelSelected(key: String)
    fun onRetry()
    fun onShowInfo()
    fun onOpenChannelList()
    fun onBack()
    fun onUseTestChannels()

    // Channel list
    fun onCloseChannelList()
    fun onOpenCategories()
    fun onCategorySelected(category: Category)
    fun onOpenSearch()
    fun onSearchQueryChanged(query: String)
    fun onChannelOptions(key: String)
    fun onToggleFavorite(key: String)
    fun onToggleHidden(key: String)
    fun onStartMove(key: String)
    fun onMoveChannel(delta: Int)
    fun onStartNumbering(key: String)
    fun onNumberTextChanged(text: String)
    fun onNumberSubmit()
    fun onResetNumberingRequested(key: String)
    fun onResetNumberingConfirmed()
    fun onCloseEditor()
    fun onRefreshPlaylist()

    // Backup streams of one channel
    fun onOpenBackups(key: String)
    fun onLinkBackup(key: String, backupKey: String)
    fun onRemoveBackup(key: String, backup: StreamBackup)
    fun onStartBackupAddress(key: String)
    fun onBackupAddressChanged(text: String)
    fun onBackupAddressSubmit()

    // Account and sources
    fun onSignInModeSelected(mode: SignInMode)
    fun onSignInServerChanged(text: String)
    fun onSignInUsernameChanged(text: String)
    fun onSignInPasswordChanged(text: String)
    fun onSignInCodeChanged(text: String)
    fun onTogglePasswordVisible()
    fun onToggleRememberSession()
    fun onSignInSubmit()
    fun onOpenSources()
    fun onSourceSelected(id: String)
    fun onSyncNow()
    fun onCreateDeviceCode()
    fun onSignOut()
    fun onWelcomeShown()
    fun onCheckConnection()

    /** Pairing builds: a new code after the last one expired or could not be had. */
    fun onNewPairingCode()

    // Settings
    fun onOpenSettings()
    fun onSettingsSection(section: SettingsSection)
    fun onCycleAspectMode()
    fun onCycleBannerSeconds()
    fun onToggleClockAlways()
    fun onCycleBufferProfile()
    fun onShowChannelInfo(key: String)
}

/** Where the channels come from. [id] keys the source's cache and saved lineup. */
private sealed interface Source {
    val id: String

    /** A source from the account's catalog; [local] holds what this device learnt about it. */
    data class Remote(val catalog: CatalogSource, val local: SourceLocal) : Source {
        override val id: String get() = "remote:${catalog.id}"

        /** The Xtream sign-in, with the stream formats the provider declared at the last download. */
        val xtream: XtreamAccount?
            get() = (catalog.config as? CatalogSource.Config.Xtream)?.account?.let { account ->
                local.xtreamOutput?.let { account.copy(output = it, alternateOutput = local.xtreamAlternate) } ?: account
            }

        /** The id this device kept the same playlist's lineup under before sources came from the account. */
        val legacyId: String
            get() = when (val config = catalog.config) {
                is CatalogSource.Config.M3u -> PlaylistRepository.sourceIdOf(config.url)
                is CatalogSource.Config.Xtream -> config.account.sourceId
            }

        fun downloaded(result: PlaylistLoad.Loaded): Remote = copy(
            local = local.copy(
                cachedVersion = catalog.version,
                xtreamOutput = result.xtreamOutput ?: local.xtreamOutput,
                xtreamAlternate = if (result.xtreamOutput != null) result.xtreamAlternate else local.xtreamAlternate,
            ),
        )
    }

    data object TestChannels : Source {
        override val id: String = "test-channels"
    }
}

private val Source?.catalogId: String? get() = (this as? Source.Remote)?.catalog?.id

/** A channel being watched since its first frame: one playback history entry once it ends. */
private class Watch(val channel: LastChannel, val startedMs: Long, val startedAt: Long)

/**
 * Owns the app's [PlayerController]. [onStart] and [onStop] must follow the activity's
 * lifecycle so the player exists only while the activity is visible.
 *
 * Sources come from the signed-in account's catalog ([AccountService]). Startup never waits
 * for the network: the saved account, catalog and playlist play first, and the account is
 * synced after, on start and when the app returns to the screen. Never by polling.
 */
class MainViewModel(
    private val settings: SettingsStore,
    private val playlists: PlaylistRepository,
    private val lineups: LineupRepository,
    private val accounts: AccountService,
    engineFactory: PlaybackEngineFactory,
    private val metrics: PlaybackMetrics?,
    private val testPlaylist: (() -> InputStream)?,
    private val clock: () -> Long,
    private val computation: CoroutineDispatcher,
    settleDelayMs: Long = ChannelZapper.DEFAULT_SETTLE_DELAY_MS,
    recovery: RecoveryPolicy = RecoveryPolicy(),
    private val network: NetworkMonitor = NetworkMonitor.AlwaysOnline,
    private val pairingOnly: Boolean = false,
    /** Hands the viewer's buffer profile to whatever builds the player, before it is built. */
    private val onBufferProfile: (BufferProfile) -> Unit = {},
    /** Reads the device's own facts for the Settings screen; called off the main thread, once. */
    private val deviceFacts: (() -> DeviceFacts)? = null,
    /** Signs the address of a channel whose playlist entry names its broadcaster's token service. */
    private val signer: StreamSigner? = null,
) : ViewModel(), TvActions {

    private val _uiState = MutableStateFlow(TvUiState(testModeAvailable = testPlaylist != null, pairingOnly = pairingOnly))
    val uiState: StateFlow<TvUiState> = _uiState.asStateFlow()

    private val controller =
        PlayerController(engineFactory, viewModelScope, metrics, recovery, onPlayed = ::onPlayed, signer = signer)
    private val zapper = ChannelZapper(viewModelScope, settleDelayMs, ::playChannelAt)
    private val search = ChannelSearch()

    private var source: Source? = null
    private var lineup: Lineup? = null
    private var account: Account? = null

    /** Channel up/down move through this category: the one the playing channel was chosen from. */
    private var zapCategory: Category = Category.All
    private var zapView: ChannelView? = null

    private var tunedIndex = -1
    private var playing: LastChannel? = null

    /** The last channel that played. It is saved as soon as it plays, so even a killed app resumes it. */
    private var watched: LastChannel? = null
    private var savedWatched: LastChannel? = null
    private var watch: Watch? = null
    private var started = false
    private var restored = false

    /** A mandatory update is in front of the app: no player, so no picture or sound, until it lets go. */
    private var held = false
    private var bannerJob: Job? = null
    private var searchJob: Job? = null
    private var suggestionJob: Job? = null

    /** Opens a source: its download, then switching to it. */
    private var openJob: Job? = null
    private var refreshJob: Job? = null

    /** The catalog source being opened, kept after a failure so Check again can retry it. */
    private var pendingSourceId: String? = null

    /** The sources screen was opened from the settings and has stayed open since: Back returns there. */
    private var sourcesFromSettings = false

    /** Another device's last channel, as a key hash: the first to play when the source opens. */
    private var preferredChannel: String? = null

    /** Changes whenever the user starts choosing another source; a refresh begun before then is stale. */
    private var sourceGeneration = 0

    /** Held while a source is written and applied, so a stale refresh can never write after a new source. */
    private val sourceWrites = Mutex()

    private var signInJob: Job? = null
    private var signOutJob: Job? = null
    private var codeJob: Job? = null

    /** Checks whether the administrator has approved this TV's code; runs only while the app is on screen. */
    private var pairingJob: Job? = null
    private var pairingTicket: PairingTicket? = null
    private var pairingDeadlineMs = 0L
    private var syncJob: Job? = null
    private var lastSyncMs: Long? = null
    private var lineupSyncDelay: Job? = null

    /** What Watch Party may do with the player: see one channel's name, and tune by one. */
    val roomPlayer: RoomPlayer = RoomSide()

    /** The channel the viewer chose and that has not shown a picture yet, by key. */
    private var chosenKey: String? = null

    /** One lineup sync at a time, so each starts from what the previous one applied. */
    private val lineupSyncs = Mutex()

    /** Settings this device changed that the synced settings document doesn't have yet. */
    private var unsyncedChannel: Stamp<SyncedChannel?>? = null
    private var unsyncedSource: Stamp<String?>? = null

    init {
        viewModelScope.launch {
            controller.state.collect { playback ->
                val before = _uiState.value.playback.status
                _uiState.update { it.copy(playback = playback) }
                val status = playback.status
                if (status is PlaybackStatus.Failed && before !is PlaybackStatus.Failed) {
                    reportPlaybackError(status)
                    roomPlayer.listener?.onGaveUp()
                }
            }
        }
        viewModelScope.launch {
            network.online.collect { online ->
                val was = _uiState.value.online
                _uiState.update { it.copy(online = online) }
                if (online && !was) onConnectionBack()
            }
        }
        viewModelScope.launch { restore() }
    }

    fun onStart() {
        started = true
        if (restored) {
            if (!held) controller.start()
            launchSync(force = false)
            // A code that expired while the app was away is replaced without a press.
            launchPairing(fresh = _uiState.value.pairing !is PairingStatus.Waiting)
        }
    }

    fun onStop() {
        started = false
        // The code stays valid; the checks resume at the next start, never in the background.
        pairingJob?.cancel()
        releasePlayer()
        lineups.flush()
        if (lineupSyncDelay?.isActive == true) {
            lineupSyncDelay?.cancel()
            launchLineupSync()
        }
        pushSession()
    }

    override fun onCleared() {
        controller.stop()
    }

    /**
     * While [hold], a mandatory update covers the app: the player is released as when the app
     * leaves the screen, and the channel it played, or was settling on, plays again once the
     * update lets go.
     */
    fun holdPlayback(hold: Boolean) {
        if (held == hold) return
        held = hold
        if (hold) roomPlayer.listener?.onHeld()
        if (!started || !restored) return
        if (hold) releasePlayer() else controller.start()
    }

    private fun releasePlayer() {
        val pending = zapper.pendingIndex
        zapper.cancel()
        controller.stop()
        // With the player released this only records the channel, so the next start resumes it.
        pending?.let(::playChannelAt)
        endWatch()
        persistSession()
    }

    /** [output] is the platform video surface; see [PlayerController.setVideoOutput]. */
    fun setVideoOutput(output: Any) {
        controller.setVideoOutput(output)
    }

    fun clearVideoOutput(output: Any) {
        controller.clearVideoOutput(output)
    }

    // --- Watching ---

    override fun onChannelStep(delta: Int) {
        val view = zapView() ?: return
        val position = view.step(tunedKey(), delta)
        if (position < 0) return
        val next = view.indexAt(position)
        tunedIndex = next
        chosenKey = tunedKey()
        metrics?.onSwitchRequested()
        _uiState.update { it.copy(tuned = tunedAt(next), bannerVisible = true) }
        scheduleBannerHide()
        zapper.request(next)
        roomPlayer.listener?.onLeaving()
    }

    override fun onChannelSelected(key: String) {
        val current = lineup ?: return
        val index = current.playlist.indexOfKey(key)
        if (index < 0) return
        val guide = _uiState.value.guide
        val category = if (guide.searching || guide.category == Category.Hidden) Category.All else guide.category
        if (category != zapCategory) {
            zapCategory = category
            zapView = null
        }
        _uiState.update { it.copy(overlay = Overlay.NONE, bannerVisible = true, guide = it.guide.copy(editor = null)) }
        scheduleBannerHide()
        val state = _uiState.value
        if (key == state.playingKey && state.playback.status !is PlaybackStatus.Failed) return
        chosenKey = key
        metrics?.onSwitchRequested()
        zapper.commitNow(index)
    }

    override fun onRetry() {
        controller.retry()
    }

    override fun onShowInfo() {
        if (_uiState.value.tuned == null) return
        _uiState.update { it.copy(bannerVisible = true) }
        scheduleBannerHide()
    }

    override fun onBack() {
        val state = _uiState.value
        if (state.overlay == Overlay.CHANNEL_LIST) {
            if (state.guide.editor != null) {
                onCloseEditor()
                return
            }
            if (state.guide.categoriesOpen) {
                _uiState.update { it.copy(guide = it.guide.copy(categoriesOpen = false)) }
                return
            }
            if (state.guide.searching) {
                closeSearch()
                return
            }
        }
        if (!state.canGoBack) return
        when (state.overlay) {
            Overlay.SOURCES -> {
                if (state.sourceStatus == SourceStatus.Loading) {
                    openJob?.cancel()
                    pendingSourceId = null
                    preferredChannel = null
                }
                codeJob?.cancel()
                if (sourcesFromSettings) {
                    sourcesFromSettings = false
                    _uiState.update {
                        it.copy(
                            overlay = Overlay.SETTINGS,
                            sourceStatus = null,
                            deviceCode = null,
                            settings = it.settings.copy(returnedFromSources = true),
                        )
                    }
                    return
                }
            }
            Overlay.SIGN_IN -> signInJob?.cancel()
            Overlay.SETTINGS -> {
                // Settings open from the channel panel, so that is where Back returns.
                _uiState.update { it.copy(settings = SettingsUi()) }
                if (lineup != null) {
                    onOpenChannelList()
                    return
                }
            }
            Overlay.CHANNEL_LIST, Overlay.NONE -> Unit
        }
        _uiState.update {
            it.copy(
                overlay = Overlay.NONE,
                sourceStatus = null,
                deviceCode = null,
                signIn = if (it.signIn.status == SignInStatus.Loading) it.signIn.copy(status = SignInStatus.Idle) else it.signIn,
            )
        }
        // With nothing playing there is no video to return to; the list is where a channel is chosen.
        if (state.overlay != Overlay.CHANNEL_LIST && state.playingKey == null) onOpenChannelList()
    }

    // --- Channel list ---

    override fun onOpenChannelList() {
        val current = lineup ?: return
        bannerJob?.cancel()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                overlay = Overlay.CHANNEL_LIST,
                bannerVisible = false,
                guide = showing(current, zapCategory, it.guide.closed()),
            )
        }
    }

    /** The categories, shown in the channel panel in the channels' place. Never over an editor. */
    override fun onCloseChannelList() = _uiState.update {
        if (it.overlay != Overlay.CHANNEL_LIST) it else it.copy(overlay = Overlay.NONE, guide = it.guide.copy(categoriesOpen = false, editor = null))
    }

    override fun onOpenCategories() {
        _uiState.update { state ->
            if (state.overlay != Overlay.CHANNEL_LIST || state.guide.editor != null) return@update state
            state.copy(guide = state.guide.copy(categoriesOpen = true))
        }
    }

    override fun onCategorySelected(category: Category) {
        val current = lineup ?: return
        searchJob?.cancel()
        _uiState.update { it.copy(guide = showing(current, category, it.guide.closed())) }
    }

    override fun onOpenSearch() {
        if (lineup == null) return
        _uiState.update {
            it.copy(guide = it.guide.copy(searching = true, query = "", rows = null, editor = null, categoriesOpen = false))
        }
    }

    override fun onSearchQueryChanged(query: String) {
        if (!_uiState.value.guide.searching) return
        _uiState.update { it.copy(guide = it.guide.copy(query = query)) }
        runSearch()
    }

    override fun onChannelOptions(key: String) = openEditor(ChannelEditor.Options(key))

    override fun onShowChannelInfo(key: String) = openEditor(ChannelEditor.Info(key))

    override fun onToggleFavorite(key: String) {
        val current = lineup ?: return
        edit(current.toggleFavorite(key), editor = null)
    }

    override fun onToggleHidden(key: String) {
        val current = lineup ?: return
        val index = current.playlist.indexOfKey(key)
        if (index < 0) return
        edit(current.setHidden(key, !current.isHidden(index)), editor = null)
    }

    override fun onStartMove(key: String) {
        val current = lineup ?: return
        val guide = _uiState.value.guide
        // A move happens in a numbered list, so from search results it continues in all channels.
        if (guide.searching) {
            searchJob?.cancel()
            _uiState.update { it.copy(guide = showing(current, Category.All, it.guide.copy(searching = false, query = ""))) }
        }
        openEditor(ChannelEditor.Moving(key))
    }

    override fun onMoveChannel(delta: Int) {
        val current = lineup ?: return
        val guide = _uiState.value.guide
        val moving = guide.editor as? ChannelEditor.Moving ?: return
        val moved = current.moveInList(guide.category, moving.key, delta)
        if (moved !== current) edit(moved, editor = moving)
    }

    override fun onStartNumbering(key: String) = openEditor(ChannelEditor.Numbering(key))

    override fun onNumberTextChanged(text: String) {
        val numbering = _uiState.value.guide.editor as? ChannelEditor.Numbering ?: return
        _uiState.update { it.copy(guide = it.guide.copy(editor = numbering.copy(text = text, invalid = false))) }
    }

    override fun onNumberSubmit() {
        val current = lineup ?: return
        val numbering = _uiState.value.guide.editor as? ChannelEditor.Numbering ?: return
        val number = numbering.text.trim().toIntOrNull()
        if (number == null || number !in 1..Lineup.MAX_NUMBER || current.playlist.indexOfKey(numbering.key) < 0) {
            _uiState.update { it.copy(guide = it.guide.copy(editor = numbering.copy(invalid = true))) }
            return
        }
        edit(current.assignNumber(numbering.key, number), editor = null)
    }

    override fun onResetNumberingRequested(key: String) = openEditor(ChannelEditor.ConfirmReset(key))

    override fun onResetNumberingConfirmed() {
        val current = lineup ?: return
        if (_uiState.value.guide.editor !is ChannelEditor.ConfirmReset) return
        edit(current.resetNumbering(), editor = null)
    }

    override fun onCloseEditor() {
        val editor = _uiState.value.guide.editor
        // The address step is part of the backup list: leaving it goes back there.
        if (editor is ChannelEditor.BackupAddress) {
            onOpenBackups(editor.key)
            return
        }
        suggestionJob?.cancel()
        _uiState.update { it.copy(guide = it.guide.copy(editor = null)) }
    }

    // --- Settings ---

    override fun onOpenSettings() {
        bannerJob?.cancel()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                overlay = Overlay.SETTINGS,
                bannerVisible = false,
                guide = it.guide.closed(),
                settings = SettingsUi(device = it.settings.device, serverHost = hostOf(it.signIn.server)),
            )
        }
        viewModelScope.launch {
            val updatedAt = settings.load().playlistUpdatedAtMs
            val device = _uiState.value.settings.device ?: deviceFacts?.let { read -> withContext(computation) { read() } }
            _uiState.update { it.copy(settings = it.settings.copy(device = device, playlistUpdatedAtMs = updatedAt)) }
        }
    }

    override fun onSettingsSection(section: SettingsSection) {
        _uiState.update { it.copy(settings = it.settings.copy(section = section)) }
    }

    override fun onCycleAspectMode() = changeViewer { it.copy(aspectMode = it.aspectMode.next()) }

    override fun onCycleBannerSeconds() = changeViewer { prefs ->
        val choices = ViewerPrefs.BANNER_SECONDS
        prefs.copy(bannerSeconds = choices[(choices.indexOf(prefs.bannerSeconds) + 1) % choices.size])
    }

    override fun onToggleClockAlways() = changeViewer { it.copy(clockAlways = !it.clockAlways) }

    /** The player reads its buffer sizes when it is created, so the playing channel starts again in a new one. */
    override fun onCycleBufferProfile() {
        changeViewer { it.copy(bufferProfile = it.bufferProfile.next()) }
        onBufferProfile(_uiState.value.viewer.bufferProfile)
        if (started && restored && !held) {
            controller.stop()
            controller.start()
        }
    }

    private fun changeViewer(change: (ViewerPrefs) -> ViewerPrefs) {
        val next = change(_uiState.value.viewer)
        _uiState.update { it.copy(viewer = next) }
        viewModelScope.launch { settings.setViewerPrefs(next) }
    }

    // --- Backup streams ---

    override fun onOpenBackups(key: String) {
        val current = lineup ?: return
        if (current.playlist.indexOfKey(key) < 0) return
        _uiState.update { it.copy(guide = it.guide.copy(editor = ChannelEditor.Backups(key))) }
        findSuggestions(current, key)
    }

    override fun onLinkBackup(key: String, backupKey: String) {
        val current = lineup ?: return
        editBackups(current.addBackup(key, StreamBackup.Entry(backupKey)), key)
    }

    override fun onRemoveBackup(key: String, backup: StreamBackup) {
        val current = lineup ?: return
        editBackups(current.removeBackup(key, backup), key)
    }

    override fun onStartBackupAddress(key: String) = openEditor(ChannelEditor.BackupAddress(key))

    override fun onBackupAddressChanged(text: String) {
        val editor = _uiState.value.guide.editor as? ChannelEditor.BackupAddress ?: return
        _uiState.update { it.copy(guide = it.guide.copy(editor = editor.copy(text = text, error = null))) }
    }

    override fun onBackupAddressSubmit() {
        val current = lineup ?: return
        val editor = _uiState.value.guide.editor as? ChannelEditor.BackupAddress ?: return
        val address = StreamBackup.address(editor.text)
        val error = when {
            address == null -> BackupAddressError.INVALID
            (source as? Source.Remote)?.xtream?.isIn(address.url) == true -> BackupAddressError.CONTAINS_SIGN_IN
            current.backupsOf(editor.key).size >= StreamBackup.MAX_PER_CHANNEL -> BackupAddressError.FULL
            else -> null
        }
        if (error != null || address == null) {
            _uiState.update { it.copy(guide = it.guide.copy(editor = editor.copy(error = error))) }
            return
        }
        editBackups(current.addBackup(editor.key, address), editor.key)
    }

    private fun editBackups(next: Lineup, key: String) {
        if (next !== lineup) {
            edit(next, editor = ChannelEditor.Backups(key))
        } else {
            _uiState.update { it.copy(guide = it.guide.copy(editor = ChannelEditor.Backups(key))) }
        }
        findSuggestions(next, key)
        if (key == playing?.key) syncPlayingRequest(restart = false)
    }

    /** Looks through the whole playlist, so off the main thread. */
    private fun findSuggestions(current: Lineup, key: String) {
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch {
            val found = withContext(computation) {
                current.backupSuggestions(key).map { current.playlist.channels[it].key }
            }
            _uiState.update { state ->
                val editor = state.guide.editor
                if (editor is ChannelEditor.Backups && editor.key == key && lineup === current) {
                    state.copy(guide = state.guide.copy(editor = editor.copy(suggestions = found)))
                } else {
                    state
                }
            }
        }
    }

    /**
     * Keeps the playing channel's request equal to what the lineup and the account say now. The
     * key alone can't tell: Xtream keys are stream ids, the same in another account.
     */
    private fun syncPlayingRequest(restart: Boolean) {
        playing?.toRequest()?.let { controller.replaceRequest(it, restart) }
    }

    override fun onRefreshPlaylist() {
        val current = source as? Source.Remote ?: return
        if (refreshJob?.isActive == true || openJob?.isActive == true) return
        _uiState.update { it.copy(refreshing = true) }
        launchRefresh(current)
    }

    private fun launchRefresh(from: Source.Remote) {
        refreshJob = viewModelScope.launch {
            try {
                refresh(from)
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    /** A new source, or a new address for this one, is on its way: a running refresh may write nothing more. */
    private fun beginSourceChange() {
        sourceGeneration++
        refreshJob?.cancel()
    }

    // --- Signing in ---

    override fun onSignInModeSelected(mode: SignInMode) {
        if (signInJob?.isActive == true) return
        _uiState.update { it.copy(signIn = it.signIn.copy(mode = mode, status = SignInStatus.Idle)) }
    }

    override fun onSignInServerChanged(text: String) = editSignIn { if (it.serverEditable) it.copy(server = text.take(MAX_SERVER_LENGTH)) else it }

    override fun onSignInUsernameChanged(text: String) = editSignIn { it.copy(username = text.take(MAX_USERNAME_LENGTH)) }

    override fun onSignInPasswordChanged(text: String) = editSignIn { it.copy(password = text.take(MAX_PASSWORD_LENGTH)) }

    override fun onSignInCodeChanged(text: String) = editSignIn { it.copy(code = text.take(MAX_CODE_LENGTH)) }

    override fun onTogglePasswordVisible() {
        _uiState.update { it.copy(signIn = it.signIn.copy(passwordVisible = !it.signIn.passwordVisible)) }
    }

    override fun onToggleRememberSession() {
        if (signInJob?.isActive == true) return
        _uiState.update { it.copy(signIn = it.signIn.copy(remember = !it.signIn.remember)) }
    }

    /** A field changed: an earlier failure no longer applies. Nothing changes while signing in. */
    private fun editSignIn(change: (SignInForm) -> SignInForm) {
        if (signInJob?.isActive == true) return
        _uiState.update { it.copy(signIn = change(it.signIn).copy(status = SignInStatus.Idle)) }
    }

    override fun onSignInSubmit() {
        if (signInJob?.isActive == true) return
        val form = _uiState.value.signIn
        val server = if (form.serverEditable) form.server.trim() else accounts.defaultServer.orEmpty()
        val incomplete = when (form.mode) {
            SignInMode.PASSWORD -> form.username.isBlank() || form.password.isEmpty()
            SignInMode.CODE -> form.code.isBlank()
        }
        if (incomplete) {
            _uiState.update { it.copy(signIn = it.signIn.copy(status = SignInStatus.Failed(SignInError.INVALID_CREDENTIALS))) }
            return
        }
        _uiState.update { it.copy(signIn = it.signIn.copy(status = SignInStatus.Loading, signedOutByServer = false)) }
        signInJob = viewModelScope.launch {
            // A sign-out still running would otherwise forget the account this sign-in makes.
            signOutJob?.join()
            val result = when (form.mode) {
                SignInMode.PASSWORD -> accounts.signIn(server, form.username, form.password)
                SignInMode.CODE -> accounts.signInWithCode(server, form.code)
            }
            when (result) {
                is SignInResult.SignedIn -> {
                    if (form.serverEditable) settings.setServer(server)
                    settings.setRememberSession(form.remember)
                    signedIn(result.account)
                }
                is SignInResult.Failed -> _uiState.update {
                    it.copy(signIn = it.signIn.copy(status = SignInStatus.Failed(result.error, result.retryAfterSeconds)))
                }
            }
        }
    }

    /** Opens the source the account last watched, on any device; or its only one; or lets the user choose. */
    private suspend fun signedIn(signedIn: Account) {
        account = signedIn
        lastSyncMs = clock()
        _uiState.update {
            it.copy(
                account = signedIn.info(),
                welcome = signedIn.user.displayName,
                sources = signedIn.items(),
                signIn = it.signIn.cleared(),
            )
        }
        showSources(SourceStatus.Loading)
        val synced = syncSettingsNow()
        if (account == null) return
        chooseSource(signedIn, preferredId = synced?.activeSource?.value, lastChannel = synced?.lastChannel?.value)
    }

    override fun onWelcomeShown() {
        _uiState.update { it.copy(welcome = null) }
    }

    // --- The connection ---

    override fun onCheckConnection() {
        network.refresh()
    }

    /** The device has a network again: what failed for want of one is tried again, on the same channel or source. */
    private fun onConnectionBack() {
        val state = _uiState.value
        if (state.playback.status is PlaybackStatus.Failed) controller.retry()
        if (state.sourceStatus is SourceStatus.Failed) onSyncNow()
        if (state.pairing is PairingStatus.Failed) onNewPairingCode()
    }

    override fun onSignOut() {
        if (account == null) return
        // First, so that a sign-in or pairing that sessionEnded starts waits for it.
        launchSignOut()
        sessionEnded(byServer = false)
    }

    /** Tells the server and forgets the account on the device. A sign-in started meanwhile waits for it. */
    private fun launchSignOut() {
        signOutJob = viewModelScope.launch { accounts.signOut(remote = true) }
    }

    /**
     * The account is gone from this device: signed out here, or by the server (revoked, or the
     * account disabled). Playback stops and nothing of the account stays on screen.
     */
    private fun sessionEnded(byServer: Boolean) {
        account = null
        signInJob?.cancel()
        codeJob?.cancel()
        openJob?.cancel()
        syncJob?.cancel()
        lineupSyncDelay?.cancel()
        beginSourceChange()
        pendingSourceId = null
        preferredChannel = null
        unsyncedChannel = null
        unsyncedSource = null
        lastSyncMs = null
        watch = null
        stopPlayback()
        source = null
        lineup = null
        zapView = null
        zapCategory = Category.All
        watched = null
        savedWatched = null
        viewModelScope.launch { settings.clearAccountData() }
        _uiState.update {
            it.copy(
                overlay = Overlay.SIGN_IN,
                signIn = it.signIn.cleared(signedOutByServer = byServer),
                account = null,
                welcome = null,
                sources = emptyList(),
                activeSourceId = null,
                sourceStatus = null,
                deviceCode = null,
                channels = emptyList(),
                guide = ChannelGuide(),
                notice = null,
                canRefresh = false,
                refreshing = false,
                testMode = false,
                pairing = null,
            )
        }
        launchPairing(fresh = true)
    }

    // --- Pairing ---

    override fun onNewPairingCode() {
        pairingJob?.cancel()
        launchPairing(fresh = true)
    }

    /**
     * Pairing builds, while the sign-in screen is up and the app is on screen: opens a pairing
     * (or keeps the one open) and asks every few seconds whether the administrator approved
     * its code. It stops when the code expires, at most [PAIRING_WINDOW_MS] after it was made,
     * and when the app leaves the screen. This is the app's one repeated request, at the owner's request.
     */
    private fun launchPairing(fresh: Boolean) {
        if (!pairingOnly || !started || !restored || account != null) return
        if (_uiState.value.overlay != Overlay.SIGN_IN || pairingJob?.isActive == true) return
        val server = accounts.defaultServer ?: _uiState.value.signIn.server.trim()
        pairingJob = viewModelScope.launch {
            // A sign-out still running would otherwise forget the account this pairing makes.
            signOutJob?.join()
            var ticket = pairingTicket?.takeIf { !fresh && clock() < pairingDeadlineMs }
            if (ticket == null) {
                pairingTicket = null
                _uiState.update { it.copy(pairing = PairingStatus.Starting) }
                when (val start = accounts.startPairing(server)) {
                    is PairingStart.Started -> {
                        ticket = start.ticket
                        pairingTicket = ticket
                        pairingDeadlineMs = clock() + PAIRING_WINDOW_MS
                    }
                    is PairingStart.Failed -> {
                        _uiState.update { it.copy(pairing = PairingStatus.Failed(start.error, start.retryAfterSeconds)) }
                        return@launch
                    }
                }
            }
            _uiState.update { it.copy(pairing = PairingStatus.Waiting(ticket.code)) }
            val intervalMs = ticket.intervalSeconds.toLong().coerceIn(MIN_PAIRING_INTERVAL_S, MAX_PAIRING_INTERVAL_S) * 1_000
            // Counted as well as timed, so a clock that jumps can never keep the checks going.
            repeat((PAIRING_WINDOW_MS / intervalMs).toInt()) {
                delay(intervalMs)
                if (clock() >= pairingDeadlineMs) return@launch pairingExpired()
                when (val check = accounts.checkPairing(server, ticket)) {
                    PairingCheck.Pending -> Unit
                    PairingCheck.Expired -> return@launch pairingExpired()
                    is PairingCheck.SignedIn -> {
                        pairingTicket = null
                        _uiState.update { it.copy(pairing = null) }
                        // A paired TV stays signed in until the administrator revokes it.
                        settings.setRememberSession(true)
                        signedIn(check.account)
                        return@launch
                    }
                    is PairingCheck.Failed -> when (check.error) {
                        // The code is still good: a lost connection or a busy server is waited out.
                        SignInError.NETWORK, SignInError.SERVER -> Unit
                        SignInError.RATE_LIMITED -> delay(
                            (check.retryAfterSeconds ?: 0L).coerceIn(0L, MAX_PAIRING_INTERVAL_S) * 1_000,
                        )
                        else -> {
                            pairingTicket = null
                            _uiState.update { it.copy(pairing = PairingStatus.Failed(check.error, check.retryAfterSeconds)) }
                            return@launch
                        }
                    }
                }
            }
            pairingExpired()
        }
    }

    private fun pairingExpired() {
        pairingTicket = null
        _uiState.update { it.copy(pairing = PairingStatus.Expired) }
    }

    // --- Sources ---

    override fun onOpenSources() {
        val overlay = if (account == null) Overlay.SIGN_IN else Overlay.SOURCES
        sourcesFromSettings = overlay == Overlay.SOURCES && _uiState.value.overlay == Overlay.SETTINGS
        _uiState.update { it.copy(overlay = overlay, sourceStatus = null, deviceCode = null, guide = it.guide.copy(categoriesOpen = false)) }
        launchSync(force = false)
    }

    override fun onSourceSelected(id: String) {
        val signedIn = account ?: return
        val entry = signedIn.catalog?.sources?.find { it.id == id } ?: return
        if (source.catalogId == id && lineup != null && openJob?.isActive != true) {
            _uiState.update { it.copy(overlay = Overlay.NONE, sourceStatus = null, deviceCode = null) }
            if (_uiState.value.playingKey == null) onOpenChannelList()
            return
        }
        preferredChannel = null
        openSource(remoteOf(signedIn, entry))
    }

    override fun onSyncNow() {
        val signedIn = account ?: return
        if (_uiState.value.sourceStatus is SourceStatus.Failed) {
            val entry = pendingSourceId?.let { id -> signedIn.catalog?.sources?.find { it.id == id } }
            if (entry != null) {
                openSource(remoteOf(signedIn, entry))
                return
            }
        }
        if (syncJob?.isActive == true) return
        lastSyncMs = clock()
        _uiState.update { it.copy(refreshing = true) }
        syncJob = viewModelScope.launch {
            try {
                syncAll()
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    override fun onCreateDeviceCode() {
        if (account == null || codeJob?.isActive == true) return
        _uiState.update { it.copy(deviceCode = DeviceCode.Loading) }
        codeJob = viewModelScope.launch {
            when (val result = accounts.createSigninCode()) {
                is ApiResult.Ok -> _uiState.update { it.copy(deviceCode = DeviceCode.Shown(result.value.code, result.value.expiresAt)) }
                is ApiResult.Failed -> if (result.error == ApiError.Unauthorized) {
                    sessionEnded(byServer = true)
                } else {
                    _uiState.update { it.copy(deviceCode = DeviceCode.Failed) }
                }
                ApiResult.NotModified -> _uiState.update { it.copy(deviceCode = DeviceCode.Failed) }
            }
        }
    }

    override fun onUseTestChannels() {
        val builtIn = testPlaylist ?: return
        if (openJob?.isActive == true) return
        beginSourceChange()
        pendingSourceId = null
        openJob = viewModelScope.launch {
            when (val result = playlists.loadBuiltIn(builtIn, TEST_MODE_SCHEMES)) {
                is PlaylistLoad.Loaded -> sourceWrites.withLock {
                    settings.enterTestMode()
                    switchTo(Source.TestChannels, result.playlist)
                }
                is PlaylistLoad.Failed -> showSources(SourceStatus.Failed(result.error))
            }
        }
    }

    private fun showSources(status: SourceStatus?) {
        if (_uiState.value.overlay != Overlay.SOURCES) sourcesFromSettings = false
        _uiState.update { it.copy(overlay = Overlay.SOURCES, sourceStatus = status, guide = it.guide.copy(categoriesOpen = false)) }
    }

    /**
     * Opens [preferredId] if the account still has it, else its only source. With several and
     * none preferred, the user chooses: a channel of a source they didn't pick never just plays.
     */
    private fun chooseSource(
        signedIn: Account,
        preferredId: String?,
        lastChannel: SyncedChannel? = null,
        removed: Boolean = false,
    ) {
        val entries = signedIn.catalog?.sources.orEmpty()
        val chosen = entries.find { it.id == preferredId } ?: entries.singleOrNull()?.takeIf { !removed }
        when {
            entries.isEmpty() -> showSources(SourceStatus.Empty)
            chosen == null -> showSources(if (removed) SourceStatus.Removed(null) else null)
            else -> {
                preferredChannel = lastChannel?.takeIf { it.sourceId == chosen.id }?.keyHash
                openSource(remoteOf(signedIn, chosen))
            }
        }
    }

    /** Downloads [next], merges its synced lineup and switches to it. Back cancels it while it loads. */
    private fun openSource(next: Source.Remote) {
        openJob?.cancel()
        pendingSourceId = next.catalog.id
        beginSourceChange()
        showSources(SourceStatus.Loading)
        openJob = viewModelScope.launch {
            when (val result = download(next)) {
                is PlaylistLoad.Loaded -> {
                    val opened = next.downloaded(result)
                    val prefs = syncedPrefs(opened, result.playlist) ?: return@launch
                    sourceWrites.withLock {
                        accounts.setSourceLocal(opened.catalog.id, opened.local)
                        settings.setActiveSource(opened.catalog.id, clock())
                        pendingSourceId = null
                        switchTo(opened, result.playlist, prefs)
                    }
                    reportLoaded(opened)
                }
                is PlaylistLoad.Failed -> {
                    reportPlaylistError(next, result.error)
                    showSources(SourceStatus.Failed(result.error))
                }
            }
        }
    }

    private suspend fun download(from: Source.Remote): PlaylistLoad = when (val config = from.catalog.config) {
        is CatalogSource.Config.M3u -> playlists.import(config.url, cacheId = from.id)
        is CatalogSource.Config.Xtream -> playlists.importXtream(config.account, cacheId = from.id)
    }

    /**
     * The lineup to open [from] with: this device's, merged with the account's when the server
     * answers. Null if the server has signed this device out.
     */
    private suspend fun syncedPrefs(from: Source.Remote, playlist: Playlist): LineupPrefs? {
        val local = lineups.load(from.id, legacyId = from.legacyId)
        if (account == null) return local
        val resolver = withContext(computation) { KeyResolver.of(playlist.channels.map { it.key }, local) }
        return when (val result = lineupSyncs.withLock { accounts.syncLineup(from.catalog.id, local, resolver) }) {
            is DocSync.Synced -> result.value
            DocSync.Failed -> local
            DocSync.SignedOut -> {
                sessionEnded(byServer = true)
                null
            }
        }
    }

    // --- Syncing ---

    /** The catalog, the settings and the open source's lineup, then queued reports. Throttled unless [force]. */
    private fun launchSync(force: Boolean) {
        if (account == null || syncJob?.isActive == true) return
        val now = clock()
        if (!force && lastSyncMs?.let { now - it < RESUME_SYNC_INTERVAL_MS } == true) return
        lastSyncMs = now
        syncJob = viewModelScope.launch { syncAll() }
    }

    private suspend fun syncAll() {
        when (val refreshed = accounts.refreshCatalog()) {
            is CatalogRefresh.Changed -> catalogChanged(refreshed.account)
            CatalogRefresh.SignedOut -> return sessionEnded(byServer = true)
            CatalogRefresh.Unchanged, CatalogRefresh.Failed -> Unit
        }
        if (account == null) return
        syncSettingsNow()
        val open = source as? Source.Remote
        if (account == null) return
        if (open != null) syncLineupNow(open)
        if (account != null && !accounts.flush()) sessionEnded(byServer = true)
    }

    /**
     * The admin changed the catalog. A source that went away stops at once; one whose address
     * or sign-in changed is downloaded again, its channels keeping their customisations.
     */
    private fun catalogChanged(updated: Account) {
        val previousNames = account?.catalog?.sources.orEmpty().associate { it.id to it.name }
        account = updated
        _uiState.update { it.copy(account = updated.info(), sources = updated.items()) }
        val entries = updated.catalog?.sources.orEmpty()
        val pending = pendingSourceId
        if (pending != null && entries.none { it.id == pending }) {
            openJob?.cancel()
            pendingSourceId = null
            if (lineup == null || _uiState.value.overlay == Overlay.SOURCES) showSources(SourceStatus.Removed(previousNames[pending]))
        }
        val current = source as? Source.Remote
        if (current == null) {
            val state = _uiState.value
            if (state.overlay == Overlay.SOURCES && state.sourceStatus == SourceStatus.Empty && entries.isNotEmpty()) {
                chooseSource(updated, preferredId = null)
            }
            return
        }
        val entry = entries.find { it.id == current.catalog.id } ?: return sourceRemoved(current)
        if (entry == current.catalog) return
        val next = Source.Remote(entry, updated.local[entry.id] ?: current.local)
        if (entry.config == current.catalog.config && entry.version == current.catalog.version) {
            source = next
            return
        }
        beginSourceChange()
        source = next
        syncPlayingRequest(restart = false)
        if (entry.version != next.local.cachedVersion) launchRefresh(next)
    }

    /** The open source was removed, or its access taken away. Its stream stops; nothing else plays. */
    private fun sourceRemoved(current: Source.Remote) {
        beginSourceChange()
        lineupSyncDelay?.cancel()
        endWatch()
        stopPlayback()
        source = null
        lineup = null
        zapView = null
        zapCategory = Category.All
        forgetWatched()
        viewModelScope.launch { playlists.deleteAll() }
        if (_uiState.value.overlay != Overlay.SOURCES) sourcesFromSettings = false
        _uiState.update {
            it.copy(
                channels = emptyList(),
                guide = ChannelGuide(),
                notice = null,
                canRefresh = false,
                activeSourceId = null,
                overlay = Overlay.SOURCES,
                sourceStatus = SourceStatus.Removed(current.catalog.name),
                deviceCode = null,
            )
        }
    }

    /** Pushes this device's settings changes; the merged document, or null if the server didn't answer. */
    private suspend fun syncSettingsNow(): SettingsDoc? {
        val channel = unsyncedChannel
        val active = unsyncedSource
        val result = accounts.syncSettings { doc ->
            var next = doc
            if (channel != null) next = next.withLastChannel(channel.value, channel.at)
            if (active != null) next = next.withActiveSource(active.value, active.at)
            next
        }
        return when (result) {
            is DocSync.Synced -> {
                if (unsyncedChannel === channel) unsyncedChannel = null
                if (unsyncedSource === active) unsyncedSource = null
                result.value
            }
            DocSync.SignedOut -> {
                sessionEnded(byServer = true)
                null
            }
            DocSync.Failed -> null
        }
    }

    /** After edits pause: the lineup is synced once the user stops pressing keys. */
    private fun scheduleLineupSync() {
        if (account == null || source !is Source.Remote) return
        lineupSyncDelay?.cancel()
        lineupSyncDelay = viewModelScope.launch {
            delay(LINEUP_SYNC_DELAY_MS)
            launchLineupSync()
        }
    }

    /** A separate job, so the next edit's [scheduleLineupSync] never cancels a sync half-way. */
    private fun launchLineupSync() {
        val open = source as? Source.Remote ?: return
        viewModelScope.launch { syncLineupNow(open) }
    }

    private suspend fun syncLineupNow(from: Source.Remote) = lineupSyncs.withLock {
        val base = lineup ?: return@withLock
        if (account == null || source?.id != from.id) return@withLock
        val basePrefs = withContext(computation) { base.toPrefs() }
        val resolver = withContext(computation) { KeyResolver.of(base.playlist.channels.map { it.key }, basePrefs) }
        when (val result = accounts.syncLineup(from.catalog.id, basePrefs, resolver)) {
            is DocSync.Synced -> applySyncedPrefs(from, basePrefs, result.value)
            DocSync.SignedOut -> sessionEnded(byServer = true)
            DocSync.Failed -> Unit
        }
    }

    /**
     * Applies the lineup a sync returned. An edit made while it ran is kept ([rebase]); and it
     * must be: a sync takes any difference from the synced lineup as an edit of this device.
     */
    private suspend fun applySyncedPrefs(from: Source.Remote, basePrefs: LineupPrefs, merged: LineupPrefs) {
        while (true) {
            val current = lineup ?: return
            if (source?.id != from.id) return
            val rebuilt = withContext(computation) {
                val currentPrefs = current.toPrefs()
                val target = currentPrefs.rebase(base = basePrefs, onto = merged)
                if (target == currentPrefs) null else Lineup.build(current.playlist, target)
            }
            if (lineup !== current) continue
            if (rebuilt == null) return
            lineups.saveNow(from.id, rebuilt)
            applyLineup(rebuilt, retune = false)
            return
        }
    }

    /** When leaving the screen: the settings this device changed, then queued reports and history. */
    private fun pushSession() {
        if (account == null) return
        viewModelScope.launch {
            if (unsyncedChannel != null || unsyncedSource != null) syncSettingsNow()
            if (account != null && !accounts.flush()) sessionEnded(byServer = true)
        }
    }

    private fun reportPlaybackError(failed: PlaybackStatus.Failed) {
        val channel = playing ?: return
        val sourceId = channel.sourceId ?: return
        if (account == null) return
        accounts.report(
            DeviceEvent(
                at = accounts.serverNow(),
                kind = DeviceEvent.Kind.PLAYBACK_ERROR,
                sourceId = sourceId,
                channelKeyHash = SyncKeys.hash(channel.key),
                code = failed.detail ?: failed.error.name.lowercase(),
            ),
        )
    }

    private fun reportPlaylistError(from: Source.Remote, error: PlaylistError) {
        if (account == null) return
        accounts.report(
            DeviceEvent(at = accounts.serverNow(), kind = DeviceEvent.Kind.PLAYLIST_ERROR, sourceId = from.catalog.id, code = error.reportCode()),
        )
    }

    private fun reportLoaded(from: Source.Remote) {
        val current = lineup?.takeIf { source?.id == from.id } ?: return
        if (account == null) return
        val playlist = current.playlist
        accounts.report(
            DeviceEvent(
                at = accounts.serverNow(),
                kind = DeviceEvent.Kind.PLAYLIST_LOADED,
                sourceId = from.catalog.id,
                stats = DeviceEvent.PlaylistStats(
                    channels = playlist.size,
                    categories = current.categories().count { it.category is Category.Group },
                    skipped = playlist.skippedEntries,
                    truncated = playlist.truncated,
                ),
            ),
        )
    }

    // --- Loading ---

    private suspend fun restore() {
        var saved = settings.load()
        saved.bandwidthEstimateBps?.let(controller::seedBandwidthEstimate)
        onBufferProfile(saved.viewer.bufferProfile)
        _uiState.update { it.copy(viewer = saved.viewer) }
        val kept = accounts.restore()
        val restoredAccount = if (kept != null && !saved.rememberSession) {
            // Remember me was off: the session lasted until the app closed. Startup never waits for the server.
            launchSignOut()
            settings.clearAccountData()
            saved = settings.load()
            null
        } else {
            kept
        }
        account = restoredAccount
        val builtIn = testPlaylist?.takeIf { saved.testMode }
        val activeEntry = restoredAccount?.catalog?.sources?.find { it.id == saved.activeSourceId }
        val restoredSource: Source? = when {
            builtIn != null -> Source.TestChannels
            restoredAccount != null && activeEntry != null -> remoteOf(restoredAccount, activeEntry)
            else -> null
        }
        source = restoredSource
        // Only a channel of the source being restored; one of another source or account is no channel to resume.
        val last = saved.lastChannel?.takeIf { restoredSource != null && it.sourceId == restoredSource.catalogId }
        watched = last
        savedWatched = saved.lastChannel
        last?.let(::resume)
        restored = true
        if (started && !held) controller.start()
        _uiState.update {
            it.copy(
                account = restoredAccount?.info(),
                welcome = restoredAccount?.user?.displayName,
                sources = restoredAccount.items(),
                activeSourceId = restoredSource.catalogId,
                testMode = restoredSource == Source.TestChannels,
                canRefresh = restoredSource is Source.Remote,
                signIn = SignInForm(
                    server = accounts.defaultServer ?: saved.server.orEmpty(),
                    serverEditable = accounts.defaultServer == null,
                    remember = saved.rememberSession,
                ),
            )
        }

        when (restoredSource) {
            null -> if (restoredAccount == null) {
                _uiState.update { it.copy(overlay = Overlay.SIGN_IN) }
            } else {
                chooseSource(restoredAccount, preferredId = null, removed = saved.activeSourceId != null)
            }
            Source.TestChannels -> when (val load = playlists.loadBuiltIn(requireNotNull(builtIn), TEST_MODE_SCHEMES)) {
                is PlaylistLoad.Loaded -> applyLineup(buildLineup(restoredSource, load.playlist), retune = false)
                is PlaylistLoad.Failed -> showSources(SourceStatus.Failed(load.error))
            }
            is Source.Remote -> {
                val load = when (val config = restoredSource.catalog.config) {
                    is CatalogSource.Config.M3u -> playlists.loadCached(config.url, cacheId = restoredSource.id)
                    is CatalogSource.Config.Xtream -> playlists.loadCachedXtream(config.account, cacheId = restoredSource.id)
                }
                if (load is PlaylistLoad.Loaded) {
                    applyLineup(buildLineup(restoredSource, load.playlist), retune = false)
                    val outdated = restoredSource.local.cachedVersion != restoredSource.catalog.version
                    if ((outdated || isStale(saved.playlistUpdatedAtMs)) && openJob?.isActive != true) launchRefresh(restoredSource)
                } else {
                    openSource(restoredSource)
                }
            }
        }
        _uiState.update { it.copy(startupComplete = true) }
        if (restoredAccount != null) launchSync(force = true) else launchPairing(fresh = true)
    }

    private fun resume(last: LastChannel) {
        val request = last.toRequest() ?: return
        metrics?.expectStartupFrame()
        playing = last
        _uiState.update {
            it.copy(
                tuned = TunedChannel(last.key, last.number, last.name, last.group),
                playingKey = last.key,
                bannerVisible = true,
            )
        }
        scheduleBannerHide()
        controller.play(request)
    }

    /**
     * Downloads the current source again. Customisations carry over, matched by channel key.
     * The user may start another source at any time: that cancels this, and after every
     * suspension the source is checked again, so nothing of the old one is written or applied.
     */
    private suspend fun refresh(from: Source.Remote) {
        val generation = sourceGeneration
        fun stillCurrent() = generation == sourceGeneration && source?.id == from.id
        when (val result = download(from)) {
            is PlaylistLoad.Loaded -> sourceWrites.withLock {
                if (!stillCurrent()) return
                val updated = from.downloaded(result)
                accounts.setSourceLocal(from.catalog.id, updated.local)
                val updatedAt = clock()
                settings.setPlaylistUpdated(updatedAt)
                _uiState.update { it.copy(settings = it.settings.copy(playlistUpdatedAtMs = updatedAt)) }
                if (!stillCurrent()) return
                val rebuilt = rebuildKeepingEdits(result.playlist)
                if (!stillCurrent()) return
                source = updated
                applyLineup(rebuilt, retune = false)
                reportLoaded(updated)
            }

            is PlaylistLoad.Failed -> {
                reportPlaylistError(from, result.error)
                _uiState.update { it.copy(notice = (it.notice ?: PlaylistNotice()).copy(refreshFailed = true)) }
            }
        }
    }

    /** Builds the lineup for a new playlist from the current one, again if an edit lands meanwhile. */
    private suspend fun rebuildKeepingEdits(playlist: Playlist): Lineup {
        while (true) {
            val base = lineup ?: return buildLineup(requireNotNull(source), playlist)
            val prefs = base.toPrefs()
            val built = withContext(computation) { Lineup.build(playlist, prefs) }
            if (lineup === base) return built
        }
    }

    private suspend fun switchTo(next: Source, playlist: Playlist, prefs: LineupPrefs? = null) {
        val previous = source
        if (previous?.id != next.id) {
            endWatch()
            // A channel of the previous source is no channel to resume; the new source's first one is, once it plays.
            forgetWatched()
        }
        lineup?.let { current -> previous?.let { lineups.saveNow(it.id, current) } }
        source = next
        zapCategory = Category.All
        val built = buildLineup(next, playlist, prefs)
        val startKey = preferredChannel?.let { hash ->
            withContext(computation) { playlist.channels.firstOrNull { SyncKeys.hash(it.key) == hash }?.key }
        }
        preferredChannel = null
        if (next is Source.Remote) unsyncedSource = Stamp(next.catalog.id, accounts.serverNow())
        _uiState.update {
            it.copy(
                testMode = next == Source.TestChannels,
                canRefresh = next is Source.Remote,
                activeSourceId = next.catalogId,
                overlay = Overlay.NONE,
                sourceStatus = null,
                deviceCode = null,
            )
        }
        applyLineup(built, retune = true, startKey = startKey)
        if (next is Source.Remote) {
            // What the sync merged must be on disk: the next sync takes any difference as an edit.
            lineups.saveNow(next.id, built)
            playlists.retainOnly(next.id)
        }
    }

    private suspend fun buildLineup(from: Source, playlist: Playlist, prefs: LineupPrefs? = null): Lineup {
        val chosen = prefs ?: lineups.load(from.id, legacyId = (from as? Source.Remote)?.legacyId)
        return withContext(computation) { Lineup.build(playlist, chosen) }
    }

    /** [startKey] plays first when nothing is playing; otherwise the first channel of the list. */
    private fun applyLineup(next: Lineup, retune: Boolean, startKey: String? = null) {
        lineup = next
        zapView = null
        val loaded = next.playlist
        // The saved channel follows the playlist's latest name, number and address.
        watched = watched?.let { last -> loaded.indexOfKey(last.key).takeIf { it >= 0 }?.let(::lastChannelAt) ?: last }
        val key = _uiState.value.playingKey
        val index = key?.let(loaded::indexOfKey) ?: -1
        tunedIndex = index
        if (index >= 0) {
            playing = lastChannelAt(index)
            syncPlayingRequest(restart = retune)
        }
        _uiState.update {
            it.copy(
                channels = loaded.channels,
                notice = noticeFor(loaded, missingChannel = it.notice?.missingChannel.takeIf { key == null }),
                tuned = if (index >= 0) tunedAt(index) else it.tuned,
                guide = showing(next, it.guide.category, it.guide),
            )
        }
        if (isSearching()) runSearch()
        when {
            index >= 0 -> Unit
            key != null && !retune -> playingChannelGone(key)
            else -> {
                val start = startKey?.let(loaded::indexOfKey)?.takeIf { it >= 0 } ?: zapView()?.takeIf { it.size > 0 }?.indexAt(0)
                if (start != null) playChannelAt(start)
            }
        }
        // Last, so a room that waited for the list has its channel and not the list's first.
        roomPlayer.listener?.onListChanged()
    }

    /**
     * The channel being played is not in the playlist any more. Its stream stops, nothing else
     * is tuned in its place, and the channel list opens saying why.
     */
    private fun playingChannelGone(key: String) {
        val current = lineup ?: return
        val name = playing?.takeIf { it.key == key }?.name ?: _uiState.value.tuned?.name.orEmpty()
        endWatch()
        stopPlayback()
        if (watched?.key == key) forgetWatched()
        _uiState.update {
            it.copy(
                overlay = if (it.overlay == Overlay.SOURCES || it.overlay == Overlay.SIGN_IN) it.overlay else Overlay.CHANNEL_LIST,
                notice = (it.notice ?: PlaylistNotice()).copy(missingChannel = name),
                guide = showing(current, zapCategory, it.guide.closed()),
            )
        }
    }

    /** Stops the stream and clears what the banner and list show as playing. */
    private fun stopPlayback() {
        zapper.cancel()
        controller.clear()
        playing = null
        tunedIndex = -1
        bannerJob?.cancel()
        searchJob?.cancel()
        suggestionJob?.cancel()
        _uiState.update { it.copy(tuned = null, playingKey = null, bannerVisible = false) }
        roomPlayer.listener?.onTuned(byViewer = false)
    }

    // --- Editing ---

    private fun openEditor(editor: ChannelEditor) {
        val current = lineup ?: return
        if (current.playlist.indexOfKey(editor.key) < 0) return
        _uiState.update { it.copy(guide = it.guide.copy(editor = editor)) }
    }

    /** Applies an edited lineup: the list, banner and zapping follow at once; saving and syncing wait for edits to pause. */
    private fun edit(next: Lineup, editor: ChannelEditor?) {
        lineup = next
        zapView = null
        source?.let { lineups.scheduleSave(it.id, next) }
        scheduleLineupSync()
        val tunedKey = _uiState.value.tuned?.key
        val tunedNumber = tunedKey?.let(next::numberOfKey)
        playing = playing?.let { last -> next.numberOfKey(last.key)?.let { last.copy(number = it) } ?: last }
        watched = watched?.let { last -> next.numberOfKey(last.key)?.let { last.copy(number = it) } ?: last }
        _uiState.update {
            it.copy(
                tuned = if (tunedNumber != null) it.tuned?.copy(number = tunedNumber) else it.tuned,
                guide = showing(next, it.guide.category, it.guide.copy(editor = editor)),
            )
        }
        if (isSearching()) runSearch()
    }

    private fun showing(current: Lineup, category: Category, guide: ChannelGuide): ChannelGuide {
        val categories = current.categories()
        val shown = if (categories.any { it.category == category }) category else Category.All
        // Search results index into the playlist they were found in; after a refresh they wait for the new search.
        val samePlaylist = guide.lineup?.playlist === current.playlist
        return guide.copy(
            lineup = current,
            categories = categories,
            category = shown,
            rows = if (!guide.searching) current.view(shown) else if (samePlaylist) guide.rows else null,
        )
    }

    private fun isSearching() = _uiState.value.guide.searching

    private fun runSearch() {
        val current = lineup ?: return
        val query = _uiState.value.guide.query
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val rows = withContext(computation) { search.find(current, query) }
            _uiState.update { state ->
                if (state.guide.searching && state.guide.query == query && lineup === current) {
                    state.copy(guide = state.guide.copy(rows = rows))
                } else {
                    state
                }
            }
        }
    }

    private fun closeSearch() {
        val current = lineup ?: return
        searchJob?.cancel()
        _uiState.update { it.copy(guide = showing(current, it.guide.category, it.guide.copy(searching = false, query = ""))) }
    }

    // --- Playing ---

    private fun zapView(): ChannelView? {
        zapView?.let { return it }
        val current = lineup ?: return null
        val view = current.view(zapCategory).takeIf { it.size > 0 } ?: current.view(Category.All)
        zapView = view
        return view
    }

    private fun tunedKey(): String? {
        val current = lineup
        return if (current != null && tunedIndex in 0 until current.size) {
            current.playlist.channels[tunedIndex].key
        } else {
            _uiState.value.playingKey
        }
    }

    private fun playChannelAt(index: Int) {
        if (lineup == null || index !in 0 until (lineup?.size ?: 0)) return
        val last = lastChannelAt(index)
        val request = last.toRequest() ?: return
        if (watch?.channel?.key != last.key) endWatch()
        tunedIndex = index
        playing = last
        _uiState.update {
            it.copy(tuned = tunedAt(index), playingKey = last.key, notice = it.notice?.withoutMissingChannel())
        }
        // First, since a channel that cannot play at all is given up at once.
        roomPlayer.listener?.onTuned(byViewer = chosenKey == last.key)
        controller.play(request)
    }

    private fun lastChannelAt(index: Int): LastChannel {
        val current = requireNotNull(lineup)
        val channel = current.playlist.channels[index]
        return LastChannel(
            key = channel.key,
            number = current.numberAt(index),
            name = channel.name,
            group = channel.group,
            streamUrl = channel.streamUrl,
            userAgent = channel.userAgent,
            referrer = channel.referrer,
            drmProtected = channel.drmProtected,
            sourceId = source.catalogId,
            tokenUrl = channel.tokenUrl,
        )
    }

    private fun tunedAt(index: Int): TunedChannel {
        val current = requireNotNull(lineup)
        val channel = current.playlist.channels[index]
        return TunedChannel(channel.key, current.numberAt(index), channel.name, channel.group)
    }

    /** Xtream channels are cached with placeholder addresses; the account fills in the real one only here. */
    private fun LastChannel.toRequest(): PlaybackRequest? {
        val account = (source as? Source.Remote)?.xtream
        val url = if (streamUrl.startsWith(XTREAM_PREFIX)) {
            account?.streamUrl(streamUrl) ?: return null
        } else {
            streamUrl
        }
        val headers = headersOf(userAgent, referrer)
        // Only addresses of this same channel: the provider's other format of the same stream
        // id, then the backups the user linked to this channel, in their order.
        val alternatives = buildList {
            account?.alternateStreamUrl(streamUrl)?.let {
                add(StreamAlternative(url = it, type = StreamType.infer(it), headers = headers, drmProtected = drmProtected))
            }
            lineup?.backupsOf(key)?.forEach { backup -> alternativeOf(backup)?.let(::add) }
        }
        return PlaybackRequest(
            id = key,
            url = url,
            type = StreamType.infer(url),
            loop = source == Source.TestChannels,
            logLabel = "#$number",
            headers = headers,
            drmProtected = drmProtected,
            alternatives = alternatives,
            tokenUrl = tokenUrl,
        )
    }

    private fun alternativeOf(backup: StreamBackup): StreamAlternative? = when (backup) {
        is StreamBackup.Address -> StreamAlternative(url = backup.url, type = StreamType.infer(backup.url))
        is StreamBackup.Entry -> {
            val current = lineup
            val index = current?.playlist?.indexOfKey(backup.key) ?: -1
            if (current == null || index < 0) {
                null
            } else {
                val channel = current.playlist.channels[index]
                val url = if (channel.streamUrl.startsWith(XTREAM_PREFIX)) {
                    (source as? Source.Remote)?.xtream?.streamUrl(channel.streamUrl)
                } else {
                    channel.streamUrl
                }
                url?.let {
                    StreamAlternative(
                        url = it,
                        type = StreamType.infer(it),
                        headers = headersOf(channel.userAgent, channel.referrer),
                        drmProtected = channel.drmProtected,
                        tokenUrl = channel.tokenUrl,
                    )
                }
            }
        }
    }

    /** Only a channel that played is saved; one the user tuned to that never played is not. */
    private fun onPlayed(request: PlaybackRequest) {
        val last = playing?.takeIf { it.key == request.id } ?: return
        val byViewer = chosenKey == request.id
        if (byViewer) chosenKey = null
        roomPlayer.playing?.let { roomPlayer.listener?.onPlaying(it, byViewer) }
        if (watch?.channel?.key != last.key) {
            endWatch()
            val now = accounts.serverNow()
            watch = Watch(last, clock(), now)
            val sourceId = last.sourceId
            if (sourceId != null && account != null) {
                unsyncedChannel = Stamp(SyncedChannel(sourceId, SyncKeys.hash(last.key), last.name, last.number), now)
            }
        }
        watched = last
        saveWatched()
    }

    /** The watched channel stopped: a history entry, if it was watched long enough to count. */
    private fun endWatch() {
        val ended = watch ?: return
        watch = null
        val sourceId = ended.channel.sourceId ?: return
        if (account == null) return
        val seconds = (clock() - ended.startedMs) / 1000
        if (seconds < MIN_WATCH_SECONDS) return
        accounts.recordWatched(
            HistoryEntry(
                sourceId = sourceId,
                channelKeyHash = SyncKeys.hash(ended.channel.key),
                channelName = ended.channel.name,
                startedAt = ended.startedAt,
                watchedSeconds = seconds.coerceAtMost(MAX_WATCH_SECONDS).toInt(),
            ),
        )
    }

    private inner class RoomSide : RoomPlayer {
        override var listener: RoomPlayer.Listener? = null

        override val listed: Boolean get() = lineup != null

        override val playing: RoomChannel?
            get() {
                val key = _uiState.value.playingKey ?: return null
                val current = lineup
                val index = current?.playlist?.indexOfKey(key) ?: -1
                // Until the list has loaded, the resumed channel is known by its saved name.
                if (current == null || index < 0) return this@MainViewModel.playing?.let { RoomChannels.named(it.name) }
                return RoomChannels.of(current.playlist.channels[index])
            }

        override fun has(channel: RoomChannel): Boolean = find(channel) >= 0

        override fun isPlaying(channel: RoomChannel): Boolean {
            val key = _uiState.value.playingKey ?: return false
            val current = lineup ?: return playing?.let { RoomChannels.sameName(it, channel) } == true
            return find(channel).let { it >= 0 && current.playlist.channels[it].key == key }
        }

        override fun tune(channel: RoomChannel): Boolean {
            val index = find(channel)
            val key = lineup?.playlist?.channels?.getOrNull(index)?.key ?: return false
            if ((zapView()?.positionOf(key) ?: -1) < 0) {
                zapCategory = Category.All
                zapView = null
            }
            chosenKey = null
            _uiState.update { it.copy(bannerVisible = true) }
            scheduleBannerHide()
            metrics?.onSwitchRequested()
            zapper.commitNow(index)
            return true
        }

        override fun quiet(on: Boolean) = controller.quiet(on)

        override fun onSessionEnded() {
            if (account != null) sessionEnded(byServer = true)
        }

        private fun find(channel: RoomChannel): Int =
            lineup?.let { RoomChannels.find(it, channel, _uiState.value.playingKey) } ?: -1
    }

    private fun saveWatched() {
        val last = watched ?: return
        if (last == savedWatched) return
        savedWatched = last
        viewModelScope.launch { settings.setLastChannel(last) }
    }

    private fun forgetWatched() {
        if (watched == null && savedWatched == null) return
        watched = null
        savedWatched = null
        viewModelScope.launch { settings.clearLastChannel() }
    }

    private fun persistSession() {
        saveWatched()
        val bandwidth = controller.latestBandwidthEstimate ?: return
        viewModelScope.launch { settings.setBandwidthEstimate(bandwidth) }
    }

    private fun scheduleBannerHide() {
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            delay(_uiState.value.viewer.bannerSeconds * 1_000L)
            _uiState.update { it.copy(bannerVisible = false) }
        }
    }

    private fun isStale(updatedAtMs: Long?) = updatedAtMs == null || clock() - updatedAtMs > PLAYLIST_MAX_AGE_MS

    private fun noticeFor(loaded: Playlist, missingChannel: String?): PlaylistNotice? =
        PlaylistNotice(skippedEntries = loaded.skippedEntries, truncated = loaded.truncated, missingChannel = missingChannel)
            .takeIf { it != PlaylistNotice() }

    companion object {
        const val PLAYLIST_MAX_AGE_MS = 24L * 60 * 60 * 1000

        /** Returning to the app syncs again only after this long; sign-in, Check again and edits sync at once. */
        const val RESUME_SYNC_INTERVAL_MS = 5L * 60 * 1000

        /** As long as the server keeps a pairing code (`PAIRING_TTL_MS` in `server/src/routes/pairing.ts`). */
        const val PAIRING_WINDOW_MS = 15L * 60 * 1000
        private const val MIN_PAIRING_INTERVAL_S = 2L
        private const val MAX_PAIRING_INTERVAL_S = 60L

        /** Edits are synced once keys have been quiet this long. */
        const val LINEUP_SYNC_DELAY_MS = 2_000L

        /** A channel watched for less is zapped past, not watched: it makes no history entry. */
        const val MIN_WATCH_SECONDS = 10L

        /** The most one history entry may hold (`docs/api.md` §4.2); a TV left on all day counts as a day. */
        const val MAX_WATCH_SECONDS = 86_400L

        const val MAX_SERVER_LENGTH = 512
        const val MAX_USERNAME_LENGTH = 64
        const val MAX_PASSWORD_LENGTH = 256
        const val MAX_CODE_LENGTH = 16

        /** Built-in test channels are debug-only assets; nothing else may use this scheme. */
        val TEST_MODE_SCHEMES: Set<String> = setOf("asset")

        private const val XTREAM_PREFIX = "${XtreamPlaylist.SCHEME}:"
    }
}

private fun remoteOf(account: Account, entry: CatalogSource) = Source.Remote(entry, account.local[entry.id] ?: SourceLocal())

private fun Account.info() = AccountInfo(displayName = user.displayName, username = user.username, admin = user.role == Role.ADMIN)

private fun Account?.items(): List<SourceItem> =
    this?.catalog?.sources.orEmpty().sortedBy { it.position }.map { SourceItem(it.id, it.name) }

/** A stable, short code for a device report; class names don't survive R8. */
private fun PlaylistError.reportCode(): String = when (this) {
    PlaylistError.InvalidUrl -> "invalid_url"
    PlaylistError.Network -> "network"
    is PlaylistError.Http -> "http_$code"
    PlaylistError.TooLarge -> "too_large"
    PlaylistError.NoChannels -> "no_channels"
    PlaylistError.Storage -> "storage"
    PlaylistError.InvalidServer -> "invalid_server"
    PlaylistError.MissingUsername -> "missing_username"
    PlaylistError.MissingPassword -> "missing_password"
    PlaylistError.InvalidCredentialCharacters -> "invalid_credential_characters"
    PlaylistError.InvalidCredentials -> "invalid_credentials"
    PlaylistError.AccountExpired -> "account_expired"
    PlaylistError.AccountDisabled -> "account_disabled"
    PlaylistError.NotXtream -> "not_xtream"
    PlaylistError.CredentialsUnavailable -> "credentials_unavailable"
}

private fun AspectMode.next(): AspectMode = AspectMode.entries[(ordinal + 1) % AspectMode.entries.size]

private fun BufferProfile.next(): BufferProfile = BufferProfile.entries[(ordinal + 1) % BufferProfile.entries.size]

/** The host of a server address, for display: its path and query can carry what should not be shown. */
private fun hostOf(address: String): String? = try {
    URI(address.trim()).host
} catch (e: URISyntaxException) {
    null
}

private fun headersOf(userAgent: String?, referrer: String?): Map<String, String> = buildMap {
    userAgent?.let { put("User-Agent", it) }
    referrer?.let { put("Referer", it) }
}

/** Whether [url] carries this account's sign-in: as path segments (`/live/user/pass/`), in its query or user info. */
private fun XtreamAccount.isIn(url: String): Boolean {
    val uri = try {
        URI(url)
    } catch (e: URISyntaxException) {
        return false
    }
    val segments = uri.path.orEmpty().split('/')
    val values = uri.query.orEmpty().split('&').map { it.substringAfter('=') }
    return password in segments || password in values || uri.userInfo.orEmpty().contains(password)
}
