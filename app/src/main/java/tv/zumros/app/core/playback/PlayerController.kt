package tv.zumros.app.core.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaybackRequest(
    val id: String,
    val url: String,
    val type: StreamType,
    val loop: Boolean = false,
    /** Used in diagnostics; must not contain the URL. */
    val logLabel: String = "",
    val headers: Map<String, String> = emptyMap(),
    val drmProtected: Boolean = false,
) {
    // The address can carry an Xtream sign-in, so it never reaches logs or crash reports.
    override fun toString(): String =
        "PlaybackRequest(id=$id, url=<redacted>, type=$type, loop=$loop, logLabel=$logLabel, drmProtected=$drmProtected)"
}

sealed interface PlaybackStatus {
    data object Idle : PlaybackStatus
    data object Preparing : PlaybackStatus
    data object Playing : PlaybackStatus
    data object Buffering : PlaybackStatus
    data class Failed(val error: PlaybackError) : PlaybackStatus
}

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val request: PlaybackRequest? = null,
    val videoAspectRatio: Float? = null,
)

/**
 * Owns the app's single [PlaybackEngine]: created in [start], released in [stop], and
 * reused by every [play] call in between. All methods must be called on the main thread.
 */
class PlayerController(
    private val engineFactory: PlaybackEngineFactory,
    private val scope: CoroutineScope,
    private val metrics: PlaybackMetrics? = null,
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
) {
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    var latestBandwidthEstimate: Long? = null
        private set

    private var engine: PlaybackEngine? = null
    private var videoOutput: Any? = null
    private var request: PlaybackRequest? = null
    private var resolvedType = StreamType.PROGRESSIVE
    private var triedHls = false
    private var networkRetries = 0
    private var hasBeenReady = false
    private var rebuffering = false
    private var retryJob: Job? = null

    val isStarted: Boolean get() = engine != null

    fun play(request: PlaybackRequest) {
        this.request = request
        retryJob?.cancel()
        endRebuffer()
        networkRetries = 0
        triedHls = false
        hasBeenReady = false
        // The previous aspect ratio stays until the new stream reports its size, so the
        // surface doesn't stretch the last frame to full screen while zapping.
        _state.update { PlaybackState(PlaybackStatus.Preparing, request, it.videoAspectRatio) }
        if (request.drmProtected) {
            fail(PlaybackError.PROTECTED_STREAM, errorCode = null)
            return
        }
        if (request.type == StreamType.UNSUPPORTED) {
            fail(PlaybackError.UNSUPPORTED_STREAM, errorCode = null)
            return
        }
        resolvedType = if (request.type == StreamType.UNKNOWN) StreamType.PROGRESSIVE else request.type
        engine?.load(currentSource(request))
    }

    fun retry() {
        request?.let(::play)
    }

    /** Restores an estimate persisted by an earlier session; a fresher measurement always wins. */
    fun seedBandwidthEstimate(bitsPerSecond: Long) {
        if (latestBandwidthEstimate == null && bitsPerSecond > 0) latestBandwidthEstimate = bitsPerSecond
    }

    fun start() {
        if (engine != null) return
        val created = engineFactory.create(events, latestBandwidthEstimate)
        engine = created
        videoOutput?.let(created::setVideoOutput)
        request?.let(::play)
    }

    fun stop() {
        retryJob?.cancel()
        retryJob = null
        endRebuffer()
        metrics?.onPlaybackStopped()
        engine?.release()
        engine = null
        hasBeenReady = false
        _state.update { current ->
            current.copy(status = current.status as? PlaybackStatus.Failed ?: PlaybackStatus.Idle)
        }
    }

    fun setVideoOutput(output: Any) {
        videoOutput = output
        engine?.setVideoOutput(output)
    }

    fun clearVideoOutput(output: Any) {
        if (videoOutput === output) videoOutput = null
        engine?.clearVideoOutput(output)
    }

    private fun currentSource(request: PlaybackRequest) =
        PlaybackSource(url = request.url, type = resolvedType, loop = request.loop, headers = request.headers)

    private fun setStatus(status: PlaybackStatus) {
        _state.update { it.copy(status = status) }
    }

    private fun startRebuffer() {
        if (rebuffering) return
        rebuffering = true
        metrics?.onRebufferStarted()
    }

    private fun endRebuffer() {
        if (!rebuffering) return
        rebuffering = false
        metrics?.onRebufferEnded()
    }

    private fun fail(error: PlaybackError, errorCode: Int?) {
        retryJob?.cancel()
        endRebuffer()
        setStatus(PlaybackStatus.Failed(error))
        metrics?.onError(error, errorCode)
    }

    private val events = object : PlaybackEvents {
        override fun onBuffering() {
            if (request == null || _state.value.status is PlaybackStatus.Failed) return
            if (hasBeenReady) {
                setStatus(PlaybackStatus.Buffering)
                startRebuffer()
            } else {
                setStatus(PlaybackStatus.Preparing)
            }
        }

        override fun onReady() {
            if (request == null) return
            endRebuffer()
            networkRetries = 0
            hasBeenReady = true
            setStatus(PlaybackStatus.Playing)
        }

        override fun onEnded() {
            if (request?.loop == true) return
            fail(PlaybackError.STREAM_ENDED, errorCode = null)
        }

        override fun onFirstFrameRendered() {
            metrics?.onFirstFrame(request?.logLabel)
        }

        override fun onError(errorCode: Int) {
            val current = request ?: return
            when (val action = PlaybackErrors.classify(errorCode, current.type, triedHls)) {
                ErrorAction.RecoverAtLiveEdge -> engine?.reloadAtLiveEdge()

                ErrorAction.TryAsHls -> {
                    triedHls = true
                    resolvedType = StreamType.HLS
                    engine?.load(currentSource(current))
                }

                ErrorAction.RetryNetwork -> {
                    if (networkRetries >= retryDelaysMs.size) {
                        fail(PlaybackError.NO_CONNECTION, errorCode)
                        return
                    }
                    val delayMs = retryDelaysMs[networkRetries++]
                    setStatus(if (hasBeenReady) PlaybackStatus.Buffering else PlaybackStatus.Preparing)
                    retryJob?.cancel()
                    retryJob = scope.launch {
                        delay(delayMs)
                        engine?.load(currentSource(current))
                    }
                }

                is ErrorAction.Fail -> fail(action.error, errorCode)
            }
        }

        override fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float) {
            if (width <= 0 || height <= 0) return
            val ratio = width * pixelWidthHeightRatio / height
            _state.update { it.copy(videoAspectRatio = ratio) }
        }

        override fun onDecoderInitialized(decoderName: String) {
            metrics?.onDecoderInitialized(decoderName)
        }

        override fun onVideoFormatChanged(width: Int, height: Int, bitrate: Int) {
            metrics?.onVideoFormatChanged(width, height, bitrate)
        }

        override fun onDroppedFrames(count: Int) {
            metrics?.onDroppedFrames(count)
        }

        override fun onBandwidthEstimate(bitsPerSecond: Long) {
            latestBandwidthEstimate = bitsPerSecond
            metrics?.onBandwidthEstimate(bitsPerSecond)
        }
    }

    companion object {
        val DEFAULT_RETRY_DELAYS_MS: List<Long> = listOf(1_000, 2_000, 4_000)
    }
}
