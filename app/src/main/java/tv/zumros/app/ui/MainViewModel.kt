package tv.zumros.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tv.zumros.app.core.channels.ChannelZapper
import tv.zumros.app.core.channels.stepChannelIndex
import tv.zumros.app.core.playback.PlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackMetrics
import tv.zumros.app.core.playback.PlaybackRequest
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.PlayerController
import tv.zumros.app.core.playback.StreamType
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.core.playlist.PlaylistLoad
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.SettingsStore
import java.io.InputStream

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
}

/**
 * Owns the app's [PlayerController]. [onStart] and [onStop] must follow the activity's
 * lifecycle so the player exists only while the activity is visible.
 */
class MainViewModel(
    private val settings: SettingsStore,
    private val playlists: PlaylistRepository,
    engineFactory: PlaybackEngineFactory,
    private val metrics: PlaybackMetrics?,
    private val testPlaylist: (() -> InputStream)?,
    private val clock: () -> Long,
    settleDelayMs: Long = ChannelZapper.DEFAULT_SETTLE_DELAY_MS,
) : ViewModel(), TvActions {

    private val _uiState = MutableStateFlow(TvUiState(testModeAvailable = testPlaylist != null))
    val uiState: StateFlow<TvUiState> = _uiState.asStateFlow()

    private val controller = PlayerController(engineFactory, viewModelScope, metrics)
    private val zapper = ChannelZapper(viewModelScope, settleDelayMs, ::playChannelAt)

    private var playlist: Playlist? = null
    private var tunedIndex = -1
    private var playing: LastChannel? = null
    private var testMode = false
    private var started = false
    private var restored = false
    private var bannerJob: Job? = null
    private var importJob: Job? = null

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

    override fun onChannelStep(delta: Int) {
        val channels = playlist?.channels ?: return
        val next = stepChannelIndex(tunedIndex, delta, channels.size)
        if (next < 0) return
        tunedIndex = next
        metrics?.onSwitchRequested()
        _uiState.update { it.copy(tuned = channels[next].toTuned(), bannerVisible = true) }
        scheduleBannerHide()
        zapper.request(next)
    }

    override fun onChannelSelected(key: String) {
        val index = playlist?.indexOfKey(key) ?: return
        if (index < 0) return
        _uiState.update { it.copy(overlay = Overlay.NONE, bannerVisible = true) }
        scheduleBannerHide()
        val state = _uiState.value
        if (key == state.playingKey && state.playback.status !is PlaybackStatus.Failed) return
        metrics?.onSwitchRequested()
        zapper.commitNow(index)
    }

    override fun onNextChannel() {
        val channels = playlist?.channels ?: return
        val next = stepChannelIndex(tunedIndex, 1, channels.size)
        if (next < 0) return
        metrics?.onSwitchRequested()
        _uiState.update { it.copy(bannerVisible = true) }
        scheduleBannerHide()
        zapper.commitNow(next)
    }

    override fun onRetry() {
        controller.retry()
    }

    override fun onShowInfo() {
        if (_uiState.value.tuned == null) return
        _uiState.update { it.copy(bannerVisible = true) }
        scheduleBannerHide()
    }

    override fun onOpenChannelList() {
        if (playlist == null) return
        bannerJob?.cancel()
        _uiState.update { it.copy(overlay = Overlay.CHANNEL_LIST, bannerVisible = false) }
    }

    override fun onOpenImport() {
        _uiState.update {
            it.copy(overlay = Overlay.IMPORT, importUrl = it.playlistUrl, importStatus = ImportStatus.Idle)
        }
    }

    override fun onBack() {
        val state = _uiState.value
        if (!state.canGoBack) return
        if (state.overlay == Overlay.IMPORT) importJob?.cancel()
        _uiState.update { it.copy(overlay = Overlay.NONE, importStatus = ImportStatus.Idle) }
    }

    override fun onImportUrlChanged(url: String) {
        _uiState.update { it.copy(importUrl = url) }
    }

    override fun onImportSubmit() {
        if (importJob?.isActive == true) return
        val url = _uiState.value.importUrl.trim()
        _uiState.update { it.copy(importStatus = ImportStatus.Loading) }
        importJob = viewModelScope.launch {
            when (val result = playlists.import(url)) {
                is PlaylistLoad.Loaded -> {
                    settings.setPlaylist(url, clock())
                    testMode = false
                    _uiState.update {
                        it.copy(playlistUrl = url, testMode = false, overlay = Overlay.NONE, importStatus = ImportStatus.Idle)
                    }
                    applyPlaylist(result.playlist, retune = true)
                }

                is PlaylistLoad.Failed -> _uiState.update { it.copy(importStatus = ImportStatus.Failed(result.error)) }
            }
        }
    }

    override fun onUseTestChannels() {
        val source = testPlaylist ?: return
        if (importJob?.isActive == true) return
        _uiState.update { it.copy(importStatus = ImportStatus.Loading) }
        importJob = viewModelScope.launch {
            when (val result = playlists.loadBuiltIn(source, TEST_MODE_SCHEMES)) {
                is PlaylistLoad.Loaded -> {
                    settings.enterTestMode()
                    testMode = true
                    _uiState.update { it.copy(testMode = true, overlay = Overlay.NONE, importStatus = ImportStatus.Idle) }
                    applyPlaylist(result.playlist, retune = true)
                }

                is PlaylistLoad.Failed -> _uiState.update { it.copy(importStatus = ImportStatus.Failed(result.error)) }
            }
        }
    }

    private suspend fun restore() {
        val saved = settings.load()
        saved.bandwidthEstimateBps?.let(controller::seedBandwidthEstimate)
        val builtIn = testPlaylist?.takeIf { saved.testMode }
        testMode = builtIn != null
        saved.lastChannel?.let(::resume)
        restored = true
        if (started) controller.start()
        _uiState.update {
            it.copy(playlistUrl = saved.playlistUrl.orEmpty(), importUrl = saved.playlistUrl.orEmpty(), testMode = testMode)
        }

        val savedUrl = saved.playlistUrl
        val load = when {
            builtIn != null -> playlists.loadBuiltIn(builtIn, TEST_MODE_SCHEMES)
            savedUrl != null -> playlists.loadCached(savedUrl)
            else -> null
        }
        if (load is PlaylistLoad.Loaded) {
            applyPlaylist(load.playlist, retune = false)
        } else {
            val status = if (load is PlaylistLoad.Failed) ImportStatus.Failed(load.error) else ImportStatus.Idle
            _uiState.update { it.copy(overlay = Overlay.IMPORT, importStatus = status) }
        }
        _uiState.update { it.copy(startupComplete = true) }

        if (builtIn == null && savedUrl != null && load is PlaylistLoad.Loaded && isStale(saved.playlistUpdatedAtMs)) {
            refresh(savedUrl)
        }
    }

    private fun resume(last: LastChannel) {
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
        controller.play(last.toRequest(loop = testMode))
    }

    private suspend fun refresh(url: String) {
        when (val result = playlists.import(url)) {
            is PlaylistLoad.Loaded -> {
                settings.setPlaylist(url, clock())
                applyPlaylist(result.playlist, retune = false)
            }

            is PlaylistLoad.Failed -> _uiState.update {
                it.copy(notice = (it.notice ?: PlaylistNotice()).copy(refreshFailed = true))
            }
        }
    }

    private fun applyPlaylist(loaded: Playlist, retune: Boolean) {
        playlist = loaded
        val key = _uiState.value.playingKey
        val index = key?.let(loaded::indexOfKey) ?: -1
        tunedIndex = index
        if (index >= 0) playing = loaded.channels[index].toLastChannel()
        _uiState.update {
            it.copy(
                channels = loaded.channels,
                notice = noticeFor(loaded),
                tuned = if (index >= 0) loaded.channels[index].toTuned() else it.tuned,
            )
        }
        if (index < 0 && (retune || key == null)) playChannelAt(0)
    }

    private fun playChannelAt(index: Int) {
        val channel = playlist?.channels?.getOrNull(index) ?: return
        tunedIndex = index
        playing = channel.toLastChannel()
        _uiState.update { it.copy(tuned = channel.toTuned(), playingKey = channel.key) }
        controller.play(channel.toLastChannel().toRequest(loop = testMode))
    }

    private fun persistSession() {
        val last = playing
        val bandwidth = controller.latestBandwidthEstimate
        viewModelScope.launch {
            last?.let { settings.setLastChannel(it) }
            bandwidth?.let { settings.setBandwidthEstimate(it) }
        }
    }

    private fun scheduleBannerHide() {
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            delay(BANNER_TIMEOUT_MS)
            _uiState.update { it.copy(bannerVisible = false) }
        }
    }

    private fun isStale(updatedAtMs: Long?) = updatedAtMs == null || clock() - updatedAtMs > PLAYLIST_MAX_AGE_MS

    private fun noticeFor(loaded: Playlist): PlaylistNotice? =
        if (loaded.skippedEntries == 0 && !loaded.truncated) {
            null
        } else {
            PlaylistNotice(skippedEntries = loaded.skippedEntries, truncated = loaded.truncated)
        }

    companion object {
        const val BANNER_TIMEOUT_MS = 4_000L
        const val PLAYLIST_MAX_AGE_MS = 24L * 60 * 60 * 1000

        /** Built-in test channels are debug-only assets; nothing else may use this scheme. */
        val TEST_MODE_SCHEMES: Set<String> = setOf("asset")
    }
}

private fun Channel.toTuned() = TunedChannel(key, number, name, group)

private fun Channel.toLastChannel() = LastChannel(
    key = key,
    number = number,
    name = name,
    group = group,
    streamUrl = streamUrl,
    userAgent = userAgent,
    referrer = referrer,
    drmProtected = drmProtected,
)

private fun LastChannel.toRequest(loop: Boolean) = PlaybackRequest(
    id = key,
    url = streamUrl,
    type = StreamType.infer(streamUrl),
    loop = loop,
    logLabel = "#$number",
    headers = buildMap {
        userAgent?.let { put("User-Agent", it) }
        referrer?.let { put("Referer", it) }
    },
    drmProtected = drmProtected,
)
