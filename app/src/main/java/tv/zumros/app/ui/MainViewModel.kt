package tv.zumros.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.ChannelZapper
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackRequest
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlayerController
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playback.StreamAlternative
import tv.zumros.app.core.playback.StreamType
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.playlist.PlaylistLoad
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.xtream.StoredAccount
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamAccountStore
import tv.zumros.app.core.xtream.XtreamOutput
import tv.zumros.app.core.xtream.XtreamPlaylist
import tv.zumros.app.core.xtream.XtreamValidation
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.SettingsStore
import tv.zumros.app.data.settings.SourceKind
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException

interface TvActions {
    fun onChannelStep(delta: Int)
    fun onChannelSelected(key: String)
    fun onNextChannel()
    fun onRetry()
    fun onShowInfo()
    fun onOpenChannelList()
    fun onOpenImport()
    fun onBack()
    fun onImportUrlChanged(url: String)
    fun onImportSubmit()
    fun onUseTestChannels()

    // Channel list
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

    // Sources
    fun onSourceFormSelected(form: SourceForm)
    fun onXtreamServerChanged(text: String)
    fun onXtreamUsernameChanged(text: String)
    fun onXtreamPasswordChanged(text: String)
    fun onXtreamSubmit()
}

/** Where the channels come from. [id] keys the source's cache and saved lineup. */
private sealed interface Source {
    val id: String

    data class Url(val url: String) : Source {
        override val id: String get() = PlaylistRepository.sourceIdOf(url)
    }

    data class Xtream(val account: XtreamAccount) : Source {
        override val id: String get() = account.sourceId
    }

    data object TestChannels : Source {
        override val id: String = "test-channels"
    }
}

/**
 * Owns the app's [PlayerController]. [onStart] and [onStop] must follow the activity's
 * lifecycle so the player exists only while the activity is visible.
 */
class MainViewModel(
    private val settings: SettingsStore,
    private val playlists: PlaylistRepository,
    private val lineups: LineupRepository,
    private val accounts: XtreamAccountStore,
    engineFactory: PlaybackEngineFactory,
    private val metrics: PlaybackMetrics?,
    private val testPlaylist: (() -> InputStream)?,
    private val clock: () -> Long,
    private val computation: CoroutineDispatcher,
    settleDelayMs: Long = ChannelZapper.DEFAULT_SETTLE_DELAY_MS,
    recovery: RecoveryPolicy = RecoveryPolicy(),
) : ViewModel(), TvActions {

    private val _uiState = MutableStateFlow(TvUiState(testModeAvailable = testPlaylist != null))
    val uiState: StateFlow<TvUiState> = _uiState.asStateFlow()

    private val controller = PlayerController(engineFactory, viewModelScope, metrics, recovery, onPlayed = ::onPlayed)
    private val zapper = ChannelZapper(viewModelScope, settleDelayMs, ::playChannelAt)
    private val search = ChannelSearch()

    private var source: Source? = null
    private var lineup: Lineup? = null

    /** Channel up/down move through this category: the one the playing channel was chosen from. */
    private var zapCategory: Category = Category.All
    private var zapView: ChannelView? = null

    private var tunedIndex = -1
    private var playing: LastChannel? = null

    /** The last channel that played. It is saved as soon as it plays, so even a killed app resumes it. */
    private var watched: LastChannel? = null
    private var savedWatched: LastChannel? = null
    private var started = false
    private var restored = false
    private var bannerJob: Job? = null
    private var importJob: Job? = null
    private var refreshJob: Job? = null

    /** Changes whenever the user starts choosing another source; a refresh begun before then is stale. */
    private var sourceGeneration = 0

    /** Held while a source is written and applied, so a stale refresh can never write after a new source. */
    private val sourceWrites = Mutex()
    private var searchJob: Job? = null
    private var suggestionJob: Job? = null

    init {
        viewModelScope.launch {
            controller.state.collect { playback -> _uiState.update { it.copy(playback = playback) } }
        }
        viewModelScope.launch { restore() }
    }

    fun onStart() {
        started = true
        if (restored) controller.start()
    }

    fun onStop() {
        started = false
        val pending = zapper.pendingIndex
        zapper.cancel()
        controller.stop()
        // With the player released this only records the channel, so the next start resumes it.
        pending?.let(::playChannelAt)
        persistSession()
        lineups.flush()
    }

    override fun onCleared() {
        controller.stop()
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
        metrics?.onSwitchRequested()
        _uiState.update { it.copy(tuned = tunedAt(next), bannerVisible = true) }
        scheduleBannerHide()
        zapper.request(next)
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
        metrics?.onSwitchRequested()
        zapper.commitNow(index)
    }

    override fun onNextChannel() {
        val view = zapView() ?: return
        val position = view.step(tunedKey(), 1)
        if (position < 0) return
        metrics?.onSwitchRequested()
        _uiState.update { it.copy(bannerVisible = true) }
        scheduleBannerHide()
        zapper.commitNow(view.indexAt(position))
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
        if (state.overlay == Overlay.IMPORT) importJob?.cancel()
        _uiState.update { it.copy(overlay = Overlay.NONE, importStatus = ImportStatus.Idle) }
        // With nothing playing there is no video to return to; the list is where a channel is chosen.
        if (state.overlay == Overlay.IMPORT && state.playingKey == null) onOpenChannelList()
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

    /** The panel beside the sidebar with the categories, Refresh and Change playlist. Never over an editor. */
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
            (source as? Source.Xtream)?.account?.isIn(address.url) == true -> BackupAddressError.CONTAINS_SIGN_IN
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
        val current = source ?: return
        if (current is Source.TestChannels || refreshJob?.isActive == true || importJob?.isActive == true) return
        _uiState.update { it.copy(refreshing = true) }
        launchRefresh(current)
    }

    private fun launchRefresh(from: Source) {
        refreshJob = viewModelScope.launch {
            try {
                refresh(from)
            } finally {
                _uiState.update { it.copy(refreshing = false) }
            }
        }
    }

    /** A new source is on its way: a refresh of the current one is cancelled and may write nothing more. */
    private fun beginSourceChange() {
        sourceGeneration++
        refreshJob?.cancel()
    }

    // --- Sources ---

    override fun onOpenImport() {
        val current = source
        _uiState.update {
            it.copy(
                overlay = Overlay.IMPORT,
                guide = it.guide.copy(categoriesOpen = false),
                importUrl = it.playlistUrl,
                importStatus = ImportStatus.Idle,
                sourceForm = if (current is Source.Xtream) SourceForm.XTREAM else it.sourceForm,
                xtream = (current as? Source.Xtream)?.account?.toFields() ?: it.xtream,
            )
        }
    }

    override fun onImportUrlChanged(url: String) {
        _uiState.update { it.copy(importUrl = url) }
    }

    override fun onSourceFormSelected(form: SourceForm) {
        if (importJob?.isActive == true) return
        _uiState.update { it.copy(sourceForm = form, importStatus = ImportStatus.Idle) }
    }

    override fun onXtreamServerChanged(text: String) {
        _uiState.update { it.copy(xtream = it.xtream.copy(server = text)) }
    }

    override fun onXtreamUsernameChanged(text: String) {
        _uiState.update { it.copy(xtream = it.xtream.copy(username = text)) }
    }

    override fun onXtreamPasswordChanged(text: String) {
        _uiState.update { it.copy(xtream = it.xtream.copy(password = text)) }
    }

    override fun onImportSubmit() {
        if (importJob?.isActive == true) return
        val url = _uiState.value.importUrl.trim()
        _uiState.update { it.copy(importStatus = ImportStatus.Loading) }
        beginSourceChange()
        importJob = viewModelScope.launch {
            when (val result = playlists.import(url)) {
                is PlaylistLoad.Loaded -> sourceWrites.withLock {
                    settings.setPlaylist(url, clock())
                    _uiState.update { it.copy(playlistUrl = url) }
                    switchTo(Source.Url(url), result.playlist)
                }

                is PlaylistLoad.Failed -> _uiState.update { it.copy(importStatus = ImportStatus.Failed(result.error)) }
            }
        }
    }

    override fun onXtreamSubmit() {
        if (importJob?.isActive == true) return
        val fields = _uiState.value.xtream
        val account = when (val validation = XtreamAccount.validate(fields.server, fields.username, fields.password)) {
            is XtreamValidation.Invalid -> {
                _uiState.update { it.copy(importStatus = ImportStatus.Failed(validation.error)) }
                return
            }

            is XtreamValidation.Valid -> validation.account
        }
        _uiState.update { it.copy(importStatus = ImportStatus.Loading) }
        beginSourceChange()
        importJob = viewModelScope.launch {
            when (val result = playlists.importXtream(account)) {
                is PlaylistLoad.Loaded -> sourceWrites.withLock {
                    val signedIn = account.copy(
                        output = result.xtreamOutput ?: XtreamOutput.TS,
                        alternateOutput = result.xtreamAlternate,
                    )
                    // Unsaved, the account still works now; the next start asks to sign in again.
                    if (!accounts.save(signedIn)) accounts.clear()
                    settings.setXtreamSource(clock())
                    switchTo(Source.Xtream(signedIn), result.playlist)
                }

                is PlaylistLoad.Failed -> _uiState.update { it.copy(importStatus = ImportStatus.Failed(result.error)) }
            }
        }
    }

    override fun onUseTestChannels() {
        val builtIn = testPlaylist ?: return
        if (importJob?.isActive == true) return
        _uiState.update { it.copy(importStatus = ImportStatus.Loading) }
        beginSourceChange()
        importJob = viewModelScope.launch {
            when (val result = playlists.loadBuiltIn(builtIn, TEST_MODE_SCHEMES)) {
                is PlaylistLoad.Loaded -> sourceWrites.withLock {
                    settings.enterTestMode()
                    switchTo(Source.TestChannels, result.playlist)
                }

                is PlaylistLoad.Failed -> _uiState.update { it.copy(importStatus = ImportStatus.Failed(result.error)) }
            }
        }
    }

    // --- Loading ---

    private suspend fun restore() {
        val storedAccount = viewModelScope.async { accounts.load() }
        val saved = settings.load()
        saved.bandwidthEstimateBps?.let(controller::seedBandwidthEstimate)
        watched = saved.lastChannel
        savedWatched = saved.lastChannel
        val builtIn = testPlaylist?.takeIf { saved.testMode }
        val savedUrl = saved.playlistUrl
        val kind = saved.source ?: savedUrl?.let { SourceKind.M3U_URL }
        var unavailable: PlaylistError? = null
        val restoredSource = when {
            builtIn != null -> Source.TestChannels
            kind == SourceKind.XTREAM -> when (val stored = storedAccount.await()) {
                is StoredAccount.Available -> Source.Xtream(stored.account)
                StoredAccount.None, StoredAccount.Unreadable -> {
                    unavailable = PlaylistError.CredentialsUnavailable
                    null
                }
            }

            kind == SourceKind.M3U_URL && savedUrl != null -> Source.Url(savedUrl)
            else -> null
        }
        if (kind == SourceKind.M3U_URL && builtIn == null) {
            // A sign-in left behind by an interrupted switch to a playlist URL.
            storedAccount.cancel()
            accounts.clear()
        }
        source = restoredSource
        saved.lastChannel?.let(::resume)
        restored = true
        if (started) controller.start()
        _uiState.update {
            it.copy(
                playlistUrl = savedUrl.orEmpty(),
                importUrl = savedUrl.orEmpty(),
                testMode = restoredSource == Source.TestChannels,
                canRefresh = restoredSource is Source.Url || restoredSource is Source.Xtream,
                sourceForm = if (kind == SourceKind.XTREAM) SourceForm.XTREAM else SourceForm.PLAYLIST_URL,
                xtream = (restoredSource as? Source.Xtream)?.account?.toFields() ?: XtreamFields(),
            )
        }

        val load = when (restoredSource) {
            Source.TestChannels -> playlists.loadBuiltIn(requireNotNull(builtIn), TEST_MODE_SCHEMES)
            is Source.Xtream -> playlists.loadCachedXtream(restoredSource.account)
            is Source.Url -> playlists.loadCached(restoredSource.url)
            null -> unavailable?.let { PlaylistLoad.Failed(it) }
        }
        if (load is PlaylistLoad.Loaded && restoredSource != null) {
            applyLineup(buildLineup(restoredSource, load.playlist), retune = false)
        } else {
            val status = if (load is PlaylistLoad.Failed) ImportStatus.Failed(load.error) else ImportStatus.Idle
            _uiState.update { it.copy(overlay = Overlay.IMPORT, importStatus = status) }
        }
        _uiState.update { it.copy(startupComplete = true) }

        val refreshable = restoredSource is Source.Url || restoredSource is Source.Xtream
        if (refreshable && load is PlaylistLoad.Loaded && isStale(saved.playlistUpdatedAtMs) && importJob?.isActive != true) {
            launchRefresh(requireNotNull(restoredSource))
        }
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
    private suspend fun refresh(from: Source) {
        val generation = sourceGeneration
        fun stillCurrent() = generation == sourceGeneration && source == from
        val result = when (from) {
            is Source.Url -> playlists.import(from.url)
            is Source.Xtream -> playlists.importXtream(from.account)
            Source.TestChannels -> return
        }
        when (result) {
            is PlaylistLoad.Loaded -> sourceWrites.withLock {
                if (!stillCurrent()) return
                var updated: Source.Xtream? = null
                if (from is Source.Xtream) {
                    settings.setXtreamSource(clock())
                    val output = result.xtreamOutput
                    val alternate = result.xtreamAlternate
                    if (output != null && (output != from.account.output || alternate != from.account.alternateOutput)) {
                        if (!stillCurrent()) return
                        updated = Source.Xtream(from.account.copy(output = output, alternateOutput = alternate))
                        accounts.save(updated.account)
                    }
                } else if (from is Source.Url) {
                    settings.setPlaylist(from.url, clock())
                }
                if (!stillCurrent()) return
                val rebuilt = rebuildKeepingEdits(result.playlist)
                if (!stillCurrent()) return
                updated?.let { source = it }
                applyLineup(rebuilt, retune = false)
            }

            is PlaylistLoad.Failed -> _uiState.update {
                it.copy(notice = (it.notice ?: PlaylistNotice()).copy(refreshFailed = true))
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

    private suspend fun switchTo(next: Source, playlist: Playlist) {
        val previous = source
        if (previous is Source.Xtream && next !is Source.Xtream) accounts.clear()
        // A channel of the previous source is no channel to resume; the new source's first one is, once it plays.
        forgetWatched()
        lineup?.let { current -> previous?.let { lineups.saveNow(it.id, current) } }
        source = next
        zapCategory = Category.All
        val built = buildLineup(next, playlist)
        _uiState.update {
            it.copy(
                testMode = next == Source.TestChannels,
                canRefresh = next is Source.Url || next is Source.Xtream,
                xtream = (next as? Source.Xtream)?.account?.toFields() ?: XtreamFields(),
                sourceForm = if (next is Source.Xtream) SourceForm.XTREAM else SourceForm.PLAYLIST_URL,
                overlay = Overlay.NONE,
                importStatus = ImportStatus.Idle,
            )
        }
        applyLineup(built, retune = true)
        if (next !is Source.TestChannels) playlists.retainOnly(next.id)
    }

    private suspend fun buildLineup(from: Source, playlist: Playlist): Lineup {
        val prefs: LineupPrefs = lineups.load(from.id)
        return withContext(computation) { Lineup.build(playlist, prefs) }
    }

    private fun applyLineup(next: Lineup, retune: Boolean) {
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
                val view = zapView() ?: return
                if (view.size > 0) playChannelAt(view.indexAt(0))
            }
        }
    }

    /**
     * The channel being played is not in the playlist any more. Its stream stops, nothing else
     * is tuned in its place, and the channel list opens saying why.
     */
    private fun playingChannelGone(key: String) {
        val current = lineup ?: return
        val name = playing?.takeIf { it.key == key }?.name ?: _uiState.value.tuned?.name.orEmpty()
        zapper.cancel()
        controller.clear()
        playing = null
        tunedIndex = -1
        if (watched?.key == key) forgetWatched()
        bannerJob?.cancel()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                tuned = null,
                playingKey = null,
                bannerVisible = false,
                overlay = if (it.overlay == Overlay.IMPORT) Overlay.IMPORT else Overlay.CHANNEL_LIST,
                notice = (it.notice ?: PlaylistNotice()).copy(missingChannel = name),
                guide = showing(current, zapCategory, it.guide.closed()),
            )
        }
    }

    // --- Editing ---

    private fun openEditor(editor: ChannelEditor) {
        val current = lineup ?: return
        if (current.playlist.indexOfKey(editor.key) < 0) return
        _uiState.update { it.copy(guide = it.guide.copy(editor = editor)) }
    }

    /** Applies an edited lineup: the list, banner and zapping follow at once; saving waits for edits to pause. */
    private fun edit(next: Lineup, editor: ChannelEditor?) {
        lineup = next
        zapView = null
        source?.let { lineups.scheduleSave(it.id, next) }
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
        tunedIndex = index
        playing = last
        _uiState.update {
            it.copy(tuned = tunedAt(index), playingKey = last.key, notice = it.notice?.withoutMissingChannel())
        }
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
        )
    }

    private fun tunedAt(index: Int): TunedChannel {
        val current = requireNotNull(lineup)
        val channel = current.playlist.channels[index]
        return TunedChannel(channel.key, current.numberAt(index), channel.name, channel.group)
    }

    /** Xtream channels are cached with placeholder addresses; the account fills in the real one only here. */
    private fun LastChannel.toRequest(): PlaybackRequest? {
        val account = (source as? Source.Xtream)?.account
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
                    (source as? Source.Xtream)?.account?.streamUrl(channel.streamUrl)
                } else {
                    channel.streamUrl
                }
                url?.let {
                    StreamAlternative(
                        url = it,
                        type = StreamType.infer(it),
                        headers = headersOf(channel.userAgent, channel.referrer),
                        drmProtected = channel.drmProtected,
                    )
                }
            }
        }
    }

    /** Only a channel that played is saved; one the user tuned to that never played is not. */
    private fun onPlayed(request: PlaybackRequest) {
        val last = playing?.takeIf { it.key == request.id } ?: return
        watched = last
        saveWatched()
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
            delay(BANNER_TIMEOUT_MS)
            _uiState.update { it.copy(bannerVisible = false) }
        }
    }

    private fun isStale(updatedAtMs: Long?) = updatedAtMs == null || clock() - updatedAtMs > PLAYLIST_MAX_AGE_MS

    private fun noticeFor(loaded: Playlist, missingChannel: String?): PlaylistNotice? =
        PlaylistNotice(skippedEntries = loaded.skippedEntries, truncated = loaded.truncated, missingChannel = missingChannel)
            .takeIf { it != PlaylistNotice() }

    companion object {
        const val BANNER_TIMEOUT_MS = 4_000L
        const val PLAYLIST_MAX_AGE_MS = 24L * 60 * 60 * 1000

        /** Built-in test channels are debug-only assets; nothing else may use this scheme. */
        val TEST_MODE_SCHEMES: Set<String> = setOf("asset")

        private const val XTREAM_PREFIX = "${XtreamPlaylist.SCHEME}:"
    }
}

private fun XtreamAccount.toFields() = XtreamFields(server = server, username = username, password = password)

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
