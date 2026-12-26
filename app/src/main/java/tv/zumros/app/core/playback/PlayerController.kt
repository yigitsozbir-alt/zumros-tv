package tv.zumros.app.core.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Another address of the SAME channel as the request that carries it: the same stream in
 * another format, or a backup the user linked to this channel. Never a different channel.
 */
data class StreamAlternative(
    val url: String,
    val type: StreamType,
    val headers: Map<String, String> = emptyMap(),
    val drmProtected: Boolean = false,
    /**
     * Set for an address the broadcaster's services sign before it can play: [url] is then
     * the player's metadata service and this its token service ([StreamSigner]).
     */
    val tokenUrl: String? = null,
) {
    // The address can carry an Xtream sign-in, so it never reaches logs or crash reports.
    override fun toString(): String =
        "StreamAlternative(url=<redacted>, type=$type, drmProtected=$drmProtected, signed=${tokenUrl != null})"
}

data class PlaybackRequest(
    val id: String,
    val url: String,
    val type: StreamType,
    val loop: Boolean = false,
    /** Used in diagnostics; must not contain the URL. */
    val logLabel: String = "",
    val headers: Map<String, String> = emptyMap(),
    val drmProtected: Boolean = false,
    /** Tried in order when [url] fails; recovery never leaves the channel [id]. */
    val alternatives: List<StreamAlternative> = emptyList(),
    /** See [StreamAlternative.tokenUrl]; [url] is played only once a service has signed it. */
    val tokenUrl: String? = null,
) {
    // The address can carry an Xtream sign-in, so it never reaches logs or crash reports.
    override fun toString(): String =
        "PlaybackRequest(id=$id, url=<redacted>, type=$type, loop=$loop, logLabel=$logLabel, " +
            "drmProtected=$drmProtected, alternatives=${alternatives.size}, signed=${tokenUrl != null})"
}

sealed interface PlaybackStatus {
    data object Idle : PlaybackStatus
    data object Preparing : PlaybackStatus
    data object Playing : PlaybackStatus
    data object Buffering : PlaybackStatus

    /**
     * [triedAddresses] counts the channel's addresses tried before recovery gave up. [detail]
     * is a short code for the device's diagnostics, such as a [SigningFailure.code]; never an address.
     */
    data class Failed(val error: PlaybackError, val triedAddresses: Int = 1, val detail: String? = null) : PlaybackStatus
}

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val request: PlaybackRequest? = null,
    val videoAspectRatio: Float? = null,
    /** Which of the channel's [addresses] is loaded, from 1; 1 is the playlist's own address. */
    val address: Int = 1,
    val addresses: Int = 1,
    /** From a failure until the channel plays again or recovery gives up. */
    val recovering: Boolean = false,
    /**
     * This channel has played since it was tuned: its first video frame was shown or, for a
     * stream without video, its sound started. Only then does it count as watched.
     */
    val played: Boolean = false,
    /**
     * Playback keeps stalling and the channel has no other address left to try: shown as a
     * warning while it goes on playing. Cleared by stable playback.
     */
    val unstable: Boolean = false,
)

/**
 * How hard [PlayerController] tries to recover a failing channel, always within that channel.
 * - A transient failure (network error, stall) retries the address [retriesPerAddress] times,
 *   then moves to the next one. The last address left may use every [retryDelaysMs].
 * - An HTTP error, or a stream with a known end that ends, is retried once; a stream that
 *   cannot play here (format, DRM), or that the server says is gone (404, 410), is not retried.
 * - A refusal (401, 403) is retried once, after [accessDeniedDelayMs]: a provider may still
 *   count the connection just closed against its limit. A busy server (429, 503) is retried
 *   like a network error, but never sooner than it asked. Both waits also hold before the
 *   channel's next address, which is often on the same server.
 * - A live stream that ends, or whose connection the server drops after it has played, is
 *   reconnected, at most [liveEndReconnects] times in [liveEndWindowMs] per address, waiting
 *   [retryDelaysMs] in turn.
 * - Falling behind the live window is recovered at the live edge, at most
 *   [liveEdgeRecoveries] times in [liveEdgeWindowMs] per address.
 * - [unstableStalls] short stalls in [unstableWindowMs] move to the next address, or, with
 *   none left, only warn ([PlaybackState.unstable]).
 * - Moving video that shows no new frame for [frozenVideoMs] while playback goes on is
 *   reloaded, at most [frozenRecoveries] times in [frozenWindowMs] per address.
 * - Beyond those limits the address counts as failed: the next one is tried, then the error shows.
 * - At most [maxAttempts] reloads per episode. An episode ends after [stableAfterMs] of
 *   uninterrupted playback; only then is the budget restored.
 * - A signed address the stream refuses is signed anew at once, at most [signingRenewals]
 *   times in [signingRenewalWindowMs] per address; see [PlayerController].
 *
 * The limits are starting values, not yet measured on the target device.
 */
data class RecoveryPolicy(
    val retriesPerAddress: Int = 1,
    val retryDelaysMs: List<Long> = listOf(1_000, 2_000, 4_000),
    /** The pause before the next address is loaded. */
    val switchDelayMs: Long = 1_500,
    /** Rebuffering longer than this, after the channel has played, counts as a failure. 0 turns it off. */
    val stallTimeoutMs: Long = 15_000,
    /** A start that is not playing after this long counts as a failure. 0 turns it off. */
    val startTimeoutMs: Long = 30_000,
    val stableAfterMs: Long = 30_000,
    val maxAttempts: Int = 10,
    /** Addresses per channel beyond this are ignored. */
    val maxAddresses: Int = 8,
    val liveEndReconnects: Int = 6,
    val liveEndWindowMs: Long = 10 * 60_000,
    val liveEdgeRecoveries: Int = 3,
    val liveEdgeWindowMs: Long = 60_000,
    /** 0 turns the short-stall check off. */
    val unstableStalls: Int = 3,
    val unstableWindowMs: Long = 60_000,
    /** 0 turns the frozen-picture check off. */
    val frozenVideoMs: Long = 5_000,
    val frozenRecoveries: Int = 3,
    val frozenWindowMs: Long = 10 * 60_000,
    val accessDeniedDelayMs: Long = 5_000,
    val signingRenewals: Int = 3,
    val signingRenewalWindowMs: Long = 10 * 60_000,
) {
    init {
        require(retriesPerAddress >= 0 && maxAttempts >= 0 && maxAddresses >= 1)
        require(retryDelaysMs.all { it >= 0 } && switchDelayMs >= 0 && stallTimeoutMs >= 0 && startTimeoutMs >= 0)
        require(liveEndReconnects >= 0 && liveEdgeRecoveries >= 0 && unstableStalls >= 0 && frozenRecoveries >= 0)
        require(liveEndWindowMs > 0 && liveEdgeWindowMs > 0 && unstableWindowMs > 0 && frozenWindowMs > 0)
        require(frozenVideoMs >= 0 && accessDeniedDelayMs >= 0)
        require(signingRenewals >= 0 && signingRenewalWindowMs > 0)
    }
}

/**
 * Owns the app's single [PlaybackEngine]: created in [start], released in [stop], and
 * reused by every [play] call in between. All methods must be called on the main thread.
 *
 * When the loaded address fails or stalls, it recovers within the same channel: retries,
 * then the request's [PlaybackRequest.alternatives], as [recovery] allows. Recovery only
 * moves forward through the addresses: one it has left is not loaded again until the next
 * [play]. A load it gives up is stopped, and the engine's events are ignored until the next
 * load. An address that plays is remembered in memory, for this controller's lifetime
 * only, and tried first the next time the channel plays; the request itself is never changed.
 *
 * An address with a token service ([StreamAlternative.tokenUrl]) is signed by [signer] as
 * each of its loads starts, and the engine plays the signed address as HLS; the request keeps
 * the address as the playlist gave it, so nothing signed is saved. While it is signed, the
 * stream before it is stopped and a later answer for a channel already left is dropped. When
 * the stream refuses the signature (401, 403, 404, 410), a signature that was reused, or that
 * has played, has probably expired and is signed anew at once; a fresh one refused before it
 * plays is the broadcaster's answer, shown as it is.
 */
class PlayerController(
    private val engineFactory: PlaybackEngineFactory,
    private val scope: CoroutineScope,
    private val metrics: PlaybackMetrics? = null,
    private val recovery: RecoveryPolicy = RecoveryPolicy(),
    /**
     * Called once per [play] when the channel first plays ([PlaybackState.played]), at once,
     * so a quick change of channel can't hide it the way it can hide a [state] value.
     */
    private val onPlayed: (PlaybackRequest) -> Unit = {},
    /** Monotonic milliseconds, for the recovery limits per time window. */
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
    /** Signs addresses that have a token service; without it such an address can't play. */
    private val signer: StreamSigner? = null,
) {
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    var latestBandwidthEstimate: Long? = null
        private set

    private var engine: PlaybackEngine? = null
    private var videoOutput: Any? = null
    private var quiet = false
    private var request: PlaybackRequest? = null

    /** The channel's addresses: the request's own first, then its alternatives. */
    private var addresses: List<StreamAlternative> = emptyList()

    /** Indices into [addresses] in the order this episode tries them; [position] is the loaded one. */
    private var order: List<Int> = emptyList()
    private var position = 0
    private var retriesUsed = 0
    private var attempts = 0
    /** Addresses whose one retry after the stream ended is used up. Only a new [play] restores it. */
    private val endedRetried = HashSet<String>()
    /** Addresses recovery has moved on from. Only a new [play] brings them back. */
    private val left = HashSet<String>()
    /** Whether the engine is working on a load this controller still wants. Events without one are stale. */
    private var loadActive = false
    private var loadCount = 0L
    /** The id of the engine's current load; frame events of any other load are stale. */
    private var currentLoad = 0L
    /** Null until the current load's tracks are known. */
    private var hasVideo: Boolean? = null

    // Per address: how often each kind of interruption happened lately.
    private val liveEnds = EventWindow(recovery.liveEndWindowMs)
    private val liveEdgeFalls = EventWindow(recovery.liveEdgeWindowMs)
    private val shortStalls = EventWindow(recovery.unstableWindowMs)
    private val freezes = EventWindow(recovery.frozenWindowMs)
    private val renewals = EventWindow(recovery.signingRenewalWindowMs)
    /** The address the windows above count for; -1 after [play]. */
    private var countedAddress = -1
    private var enginePlaying = false
    private var frozenJob: Job? = null
    private var resolvedType = StreamType.PROGRESSIVE
    private var triedHls = false
    private var hasBeenReady = false
    private var rebuffering = false
    private var retryJob: Job? = null
    private var watchdogJob: Job? = null
    private var stableJob: Job? = null
    private var signJob: Job? = null
    /** Bumped whenever a signing is abandoned, so an answer that still arrives for it is dropped. */
    private var signTicket = 0L
    /** Whether the loaded address was signed for this load rather than reused from an earlier one. */
    private var signedFresh = false
    /** Whether the current load has become ready to play. */
    private var loadReady = false

    /** Channel id to the address that last played, for this session only. */
    private val workingAddresses = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MAX_REMEMBERED
    }

    val isStarted: Boolean get() = engine != null

    fun play(request: PlaybackRequest) {
        this.request = request
        cancelJobs()
        endRebuffer()
        addresses = addressesOf(request)
        val remembered = workingAddresses[request.id]
        val first = addresses.indexOfFirst { it.url == remembered }.coerceAtLeast(0)
        order = startingWith(first)
        position = 0
        retriesUsed = 0
        attempts = 0
        endedRetried.clear()
        left.clear()
        countedAddress = -1
        hasBeenReady = false
        // The previous aspect ratio stays until the new stream reports its size, so the
        // surface doesn't stretch the last frame to full screen while zapping.
        _state.update {
            PlaybackState(
                status = PlaybackStatus.Preparing,
                request = request,
                videoAspectRatio = it.videoAspectRatio,
                address = first + 1,
                addresses = addresses.size,
            )
        }
        loadCurrent()
    }

    fun retry() {
        request?.let(::play)
    }

    /** Stops the stream and forgets the channel, for one the playlist no longer has. The engine stays. */
    fun clear() {
        abandonLoad()
        cancelJobs()
        endRebuffer()
        request = null
        addresses = emptyList()
        order = emptyList()
        position = 0
        hasBeenReady = false
        _state.value = PlaybackState()
    }

    /**
     * Gives the playing channel a new set of alternatives without reloading it, for example
     * once the playlist has loaded after a quick start. Refused (false) for another channel,
     * when the channel's own address changed, or when the address playing now is not among
     * the new ones; [replaceRequest] handles those.
     */
    fun updateAlternatives(updated: PlaybackRequest): Boolean {
        val current = request ?: return false
        if (current.id != updated.id || !current.hasOwnAddressOf(updated)) return false
        val loadedUrl = addresses.getOrNull(order.getOrNull(position) ?: -1)?.url ?: return false
        val next = addressesOf(updated)
        val loaded = next.indexOfFirst { it.url == loadedUrl }
        if (loaded < 0) return false
        request = updated
        addresses = next
        order = listOf(loaded) + next.indices.filter { it != loaded && next[it].url !in left }
        position = 0
        _state.update { it.copy(request = updated, address = loaded + 1, addresses = next.size) }
        return true
    }

    /**
     * Brings the request of the channel being played up to date, for example after a refresh,
     * a backup edit or a sign-in to another account, so neither playback nor Retry keeps using
     * an address the channel no longer has. With the same own address only the alternatives
     * change, as [updateAlternatives]. Otherwise the old request is dropped: [updated] plays
     * from the start when [restart] or while the channel is playing or recovering; a failed or
     * stopped channel only keeps it, for Retry or the next [start]. Ignored for another channel.
     */
    fun replaceRequest(updated: PlaybackRequest, restart: Boolean) {
        val current = request ?: return
        if (current.id != updated.id || updateAlternatives(updated)) return
        if (restart || (engine != null && !failed())) {
            play(updated)
        } else {
            request = updated
            _state.update { it.copy(request = updated) }
        }
    }

    private fun PlaybackRequest.hasOwnAddressOf(other: PlaybackRequest) =
        url == other.url && type == other.type && headers == other.headers &&
            drmProtected == other.drmProtected && loop == other.loop && tokenUrl == other.tokenUrl

    /** Restores an estimate persisted by an earlier session; a fresher measurement always wins. */
    fun seedBandwidthEstimate(bitsPerSecond: Long) {
        if (latestBandwidthEstimate == null && bitsPerSecond > 0) latestBandwidthEstimate = bitsPerSecond
    }

    fun start() {
        if (engine != null) return
        val created = engineFactory.create(events, latestBandwidthEstimate)
        engine = created
        videoOutput?.let(created::setVideoOutput)
        if (quiet) created.quiet(true)
        request?.let(::play)
    }

    fun stop() {
        cancelJobs()
        endRebuffer()
        metrics?.onPlaybackStopped()
        engine?.release()
        engine = null
        loadActive = false
        hasBeenReady = false
        _state.update { current ->
            current.copy(status = current.status as? PlaybackStatus.Failed ?: PlaybackStatus.Idle, recovering = false)
        }
    }

    fun setVideoOutput(output: Any) {
        videoOutput = output
        engine?.setVideoOutput(output)
    }

    /** See [PlaybackEngine.quiet]. */
    fun quiet(on: Boolean) {
        if (quiet == on) return
        quiet = on
        engine?.quiet(on)
    }

    fun clearVideoOutput(output: Any) {
        if (videoOutput === output) videoOutput = null
        frozenJob?.cancel()
        engine?.clearVideoOutput(output)
    }

    private fun addressesOf(request: PlaybackRequest): List<StreamAlternative> =
        (listOf(StreamAlternative(request.url, request.type, request.headers, request.drmProtected, request.tokenUrl)) + request.alternatives)
            .distinctBy { it.url }
            .take(recovery.maxAddresses)

    private fun startingWith(first: Int): List<Int> = listOf(first) + addresses.indices.filter { it != first }

    private fun loaded(): StreamAlternative = addresses[order[position]]

    private fun loadCurrent() {
        val current = request ?: return
        val address = loaded()
        triedHls = false
        if (order[position] != countedAddress) {
            countedAddress = order[position]
            liveEnds.clear()
            liveEdgeFalls.clear()
            shortStalls.clear()
            freezes.clear()
            renewals.clear()
            _state.update { it.copy(unstable = false) }
        }
        _state.update { it.copy(address = order[position] + 1) }
        when {
            address.drmProtected -> return onAddressFailed(PlaybackError.PROTECTED_STREAM, errorCode = null, Retry.NEVER)
            address.type == StreamType.UNSUPPORTED ->
                return onAddressFailed(PlaybackError.UNSUPPORTED_STREAM, errorCode = null, Retry.NEVER)
            address.tokenUrl != null -> return signAndLoad(current, address)
        }
        resolvedType = if (address.type == StreamType.UNKNOWN) StreamType.PROGRESSIVE else address.type
        val engine = engine ?: return
        armWatchdog(recovery.startTimeoutMs)
        startLoad(engine, current, address)
    }

    /** The start timeout covers the signing too: a service that never answers is a failed start. */
    private fun signAndLoad(current: PlaybackRequest, address: StreamAlternative) {
        val signer = signer ?: return onAddressFailed(PlaybackError.UNSUPPORTED_STREAM, errorCode = null, Retry.NEVER)
        if (engine == null) return
        abandonLoad()
        armWatchdog(recovery.startTimeoutMs)
        val ticket = ++signTicket
        signJob = scope.launch {
            val result = signer.sign(address)
            if (ticket != signTicket) return@launch
            signJob = null
            when (result) {
                is SignResult.Signed -> {
                    val engine = engine ?: return@launch
                    signedFresh = result.fresh
                    resolvedType = StreamType.HLS
                    startLoad(engine, current, address.copy(url = result.url, type = StreamType.HLS))
                }
                is SignResult.Failed -> onSigningFailed(result.failure)
            }
        }
    }

    private fun onSigningFailed(failure: SigningFailure) {
        val detail = failure.code
        when (failure.kind) {
            SigningFailure.Kind.NETWORK, SigningFailure.Kind.TIMEOUT ->
                onAddressFailed(PlaybackError.NO_CONNECTION, errorCode = null, Retry.TRANSIENT, detail = detail)
            SigningFailure.Kind.HTTP -> when (failure.httpStatus) {
                HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> onAddressFailed(
                    PlaybackError.NOT_AUTHORIZED, errorCode = null, Retry.ONCE, recovery.accessDeniedDelayMs, detail,
                )
                HTTP_NOT_FOUND, HTTP_GONE -> onAddressFailed(PlaybackError.CHANNEL_UNAVAILABLE, errorCode = null, Retry.NEVER, detail = detail)
                HTTP_TOO_MANY_REQUESTS, in HTTP_SERVER_ERRORS -> onAddressFailed(
                    PlaybackError.SERVER_BUSY, errorCode = null, Retry.TRANSIENT, PlaybackErrors.BUSY_WAIT_DEFAULT_MS, detail,
                )
                else -> onAddressFailed(PlaybackError.UNEXPECTED_RESPONSE, errorCode = null, Retry.ONCE, detail = detail)
            }
            SigningFailure.Kind.REGION_BLOCKED ->
                onAddressFailed(PlaybackError.REGION_BLOCKED, errorCode = null, Retry.NEVER, detail = detail)
            SigningFailure.Kind.NOT_SUCCESSFUL -> if (failure.stage == SigningFailure.Stage.METADATA) {
                onAddressFailed(PlaybackError.CHANNEL_UNAVAILABLE, errorCode = null, Retry.ONCE, detail = detail)
            } else {
                onAddressFailed(PlaybackError.NOT_AUTHORIZED, errorCode = null, Retry.ONCE, recovery.accessDeniedDelayMs, detail)
            }
            // The playlist's own address is not https: asking again can't change that.
            SigningFailure.Kind.INSECURE ->
                onAddressFailed(PlaybackError.UNEXPECTED_RESPONSE, errorCode = null, Retry.NEVER, detail = detail)
            SigningFailure.Kind.INVALID_JSON, SigningFailure.Kind.TOO_LARGE,
            SigningFailure.Kind.NO_STREAM_ADDRESS, SigningFailure.Kind.INVALID_SIGNED_ADDRESS,
            -> onAddressFailed(PlaybackError.UNEXPECTED_RESPONSE, errorCode = null, Retry.ONCE, detail = detail)
        }
    }

    /**
     * The stream refused the signed [address]. A signature that was reused, or that has played,
     * has probably expired: it is signed anew at once, within the renewal limit. A fresh one
     * refused before it played is the broadcaster's answer.
     */
    private fun onSignatureRefused(address: StreamAlternative, errorCode: Int, httpStatus: Int) {
        signer?.forget(address)
        val error = if (httpStatus == HTTP_NOT_FOUND) PlaybackError.CHANNEL_UNAVAILABLE else PlaybackError.NOT_AUTHORIZED
        when {
            signedFresh && !loadReady ->
                onAddressFailed(error, errorCode, Retry.NEVER, detail = "sign.stream.http.$httpStatus")
            renewals.add(clock()) > recovery.signingRenewals ->
                onAddressFailed(error, errorCode, Retry.NEVER, detail = "sign.stream.renewals")
            else -> reloadInPlace(error, delayMs = 0)
        }
    }

    private fun reloadCurrent() {
        val current = request ?: return
        val engine = engine ?: return
        startLoad(engine, current, loaded())
    }

    private fun startLoad(engine: PlaybackEngine, current: PlaybackRequest, address: StreamAlternative) {
        loadActive = true
        loadReady = false
        currentLoad = ++loadCount
        hasVideo = null
        frozenJob?.cancel()
        engine.load(
            PlaybackSource(
                url = address.url,
                type = resolvedType,
                loop = current.loop,
                headers = address.headers,
                load = currentLoad,
            ),
        )
    }

    private fun markPlayed() {
        val current = request ?: return
        if (_state.value.played) return
        _state.update { it.copy(played = true) }
        onPlayed(current)
    }

    /** Stops a load the controller no longer wants, so it can neither play nor report anything later. */
    private fun abandonLoad() {
        if (!loadActive) return
        loadActive = false
        engine?.stop()
    }

    /** [ENDED]: once per address per [play], however long the retry then plays. */
    private enum class Retry { TRANSIENT, ONCE, ENDED, NEVER }

    /**
     * [minDelayMs]: what the server asked for; the next load, here or at the next address, waits
     * at least that. [detail] goes with the error if recovery gives up here.
     */
    private fun onAddressFailed(error: PlaybackError, errorCode: Int?, retry: Retry, minDelayMs: Long = 0, detail: String? = null) {
        abandonLoad()
        cancelJobs()
        endRebuffer()
        val last = position == order.lastIndex
        val once = minOf(1, recovery.retriesPerAddress, recovery.retryDelaysMs.size)
        val allowance = when (retry) {
            Retry.TRANSIENT -> if (last) recovery.retryDelaysMs.size else minOf(recovery.retriesPerAddress, recovery.retryDelaysMs.size)
            Retry.ONCE -> once
            Retry.ENDED -> if (loaded().url in endedRetried) 0 else once
            Retry.NEVER -> 0
        }
        val canRetry = retriesUsed < allowance
        if ((!canRetry && last) || attempts >= recovery.maxAttempts) {
            fail(error, errorCode, detail)
            return
        }
        attempts++
        val delayMs = if (canRetry) {
            if (retry == Retry.ENDED) endedRetried += loaded().url
            recovery.retryDelaysMs[retriesUsed++]
        } else {
            left += loaded().url
            position++
            retriesUsed = 0
            recovery.switchDelayMs
        }.coerceAtLeast(minDelayMs)
        metrics?.onRecoveryAttempt(order[position] + 1, addresses.size, error)
        _state.update {
            it.copy(
                status = if (hasBeenReady) PlaybackStatus.Buffering else PlaybackStatus.Preparing,
                address = order[position] + 1,
                recovering = true,
            )
        }
        retryJob = scope.launch {
            delay(delayMs)
            loadCurrent()
        }
    }

    /**
     * Loads the same address again after [delayMs], for an interruption that a fresh load
     * may cure. It counts against [RecoveryPolicy.maxAttempts] like any other reload.
     */
    private fun reloadInPlace(error: PlaybackError, delayMs: Long) {
        abandonLoad()
        cancelJobs()
        endRebuffer()
        if (attempts >= recovery.maxAttempts) {
            fail(error, errorCode = null)
            return
        }
        attempts++
        metrics?.onRecoveryAttempt(order[position] + 1, addresses.size, error)
        _state.update {
            it.copy(status = if (hasBeenReady) PlaybackStatus.Buffering else PlaybackStatus.Preparing, recovering = true)
        }
        retryJob = scope.launch {
            delay(delayMs)
            loadCurrent()
        }
    }

    /** An interruption that [window] allows [limit] times: within it the address is reloaded, beyond it it has failed. */
    private fun interrupted(error: PlaybackError, errorCode: Int?, window: EventWindow, limit: Int) {
        val count = window.add(clock())
        if (count <= limit) {
            reloadInPlace(error, retryDelay(count))
        } else {
            onAddressFailed(error, errorCode, Retry.NEVER)
        }
    }

    private fun retryDelay(count: Int): Long =
        recovery.retryDelaysMs.getOrNull(count - 1) ?: recovery.retryDelaysMs.lastOrNull() ?: 0

    /**
     * A short stall while playing. Too many move to the channel's next address; with none left,
     * or the attempt budget spent, the stream goes on and only a warning shows.
     */
    private fun onShortStall() {
        if (recovery.unstableStalls == 0) return
        if (shortStalls.add(clock()) < recovery.unstableStalls) return
        if (position < order.lastIndex && attempts < recovery.maxAttempts) {
            onAddressFailed(PlaybackError.UNSTABLE_CONNECTION, errorCode = null, Retry.NEVER)
        } else if (!_state.value.unstable) {
            metrics?.onRecoveryAttempt(order[position] + 1, addresses.size, PlaybackError.UNSTABLE_CONNECTION)
            _state.update { it.copy(unstable = true) }
        }
    }

    /** The picture has shown no new frame for [RecoveryPolicy.frozenVideoMs]; see [PlaybackEvents.onVideoFramesRendered]. */
    private fun armFrozenWatchdog() {
        frozenJob?.cancel()
        if (recovery.frozenVideoMs == 0L || videoOutput == null) return
        frozenJob = scope.launch {
            delay(recovery.frozenVideoMs)
            frozenJob = null
            if (loadActive && enginePlaying && videoOutput != null && _state.value.status == PlaybackStatus.Playing) {
                interrupted(PlaybackError.VIDEO_FROZEN, errorCode = null, freezes, recovery.frozenRecoveries)
            }
        }
    }

    private fun armWatchdog(timeoutMs: Long) {
        watchdogJob?.cancel()
        if (timeoutMs <= 0) return
        watchdogJob = scope.launch {
            delay(timeoutMs)
            onAddressFailed(PlaybackError.NO_CONNECTION, errorCode = null, Retry.TRANSIENT)
        }
    }

    /**
     * Uninterrupted playback ends the recovery: the attempt budget and the playing address's
     * retries are full again. The retry after an ended stream stays used, and addresses
     * already left stay left, until the next [play].
     */
    private fun armStable() {
        stableJob?.cancel()
        stableJob = scope.launch {
            delay(recovery.stableAfterMs)
            attempts = 0
            retriesUsed = 0
            if (_state.value.unstable) _state.update { it.copy(unstable = false) }
        }
    }

    private fun cancelJobs() {
        retryJob?.cancel()
        retryJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        stableJob?.cancel()
        stableJob = null
        frozenJob?.cancel()
        frozenJob = null
        signJob?.cancel()
        signJob = null
        signTicket++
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

    private fun fail(error: PlaybackError, errorCode: Int?, detail: String? = null) {
        cancelJobs()
        endRebuffer()
        _state.update {
            it.copy(status = PlaybackStatus.Failed(error, triedAddresses = left.size + 1, detail = detail), recovering = false)
        }
        metrics?.onError(error, errorCode)
    }

    private fun failed() = _state.value.status is PlaybackStatus.Failed

    private val events = object : PlaybackEvents {
        override fun onBuffering() {
            if (!loadActive || request == null || failed()) return
            stableJob?.cancel()
            frozenJob?.cancel()
            if (hasBeenReady) {
                // A reload's own buffering is part of a recovery, not a new stall.
                val shortStall = !_state.value.recovering
                _state.update { it.copy(status = PlaybackStatus.Buffering) }
                startRebuffer()
                armWatchdog(recovery.stallTimeoutMs)
                if (shortStall) onShortStall()
            } else {
                _state.update { it.copy(status = PlaybackStatus.Preparing) }
            }
        }

        override fun onReady() {
            val current = request ?: return
            if (!loadActive || failed()) return
            watchdogJob?.cancel()
            endRebuffer()
            // The last address left keeps the old rule: a reconnect restores its network
            // retries. Its retry after the stream ended is not restored (Retry.ENDED).
            if (position == order.lastIndex) retriesUsed = 0
            hasBeenReady = true
            loadReady = true
            val url = loaded().url
            if (url == current.url) workingAddresses.remove(current.id) else workingAddresses[current.id] = url
            _state.update { it.copy(status = PlaybackStatus.Playing, recovering = false) }
            if (hasVideo == false) markPlayed()
            armStable()
        }

        override fun onTracksChanged(hasVideo: Boolean) {
            if (!loadActive || request == null) return
            this@PlayerController.hasVideo = hasVideo
            if (!hasVideo && _state.value.status == PlaybackStatus.Playing) markPlayed()
        }

        override fun onEnded(live: Boolean) {
            if (!loadActive || request?.loop == true || failed()) return
            if (live) {
                interrupted(PlaybackError.STREAM_ENDED, errorCode = null, liveEnds, recovery.liveEndReconnects)
            } else {
                onAddressFailed(PlaybackError.STREAM_ENDED, errorCode = null, Retry.ENDED)
            }
        }

        override fun onPlayingChanged(playing: Boolean) {
            enginePlaying = playing
            if (!playing) frozenJob?.cancel()
        }

        override fun onVideoFramesRendered(load: Long, frames: Int, elapsedMs: Long) {
            if (!loadActive || load != currentLoad || request == null || failed()) return
            markPlayed()
            // A still image repeated every few seconds is not moving video, and can't freeze.
            val moving = elapsedMs > 0 && frames * MILLIS_PER_SECOND >= MIN_MOVING_FPS * elapsedMs
            if (moving && enginePlaying && _state.value.status == PlaybackStatus.Playing) {
                armFrozenWatchdog()
            } else {
                frozenJob?.cancel()
            }
        }

        override fun onFirstFrameRendered(load: Long) {
            if (!loadActive || load != currentLoad || request == null) return
            metrics?.onFirstFrame(request?.logLabel)
            markPlayed()
        }

        override fun onError(errorCode: Int, failure: StreamFailure) {
            if (!loadActive || request == null || failed()) return
            val address = loaded()
            val status = failure.httpStatus
            if (address.tokenUrl != null && errorCode == MediaErrorCodes.IO_BAD_HTTP_STATUS && status in SIGNATURE_REFUSALS) {
                return onSignatureRefused(address, errorCode, status!!)
            }
            // A signed address always plays as HLS, whatever its playlist address looks like.
            val playedType = if (address.tokenUrl != null) StreamType.HLS else address.type
            when (val action = PlaybackErrors.classify(errorCode, playedType, triedHls, failure)) {
                ErrorAction.RecoverAtLiveEdge ->
                    if (liveEdgeFalls.add(clock()) <= recovery.liveEdgeRecoveries) {
                        engine?.reloadAtLiveEdge()
                    } else {
                        onAddressFailed(PlaybackError.UNSTABLE_CONNECTION, errorCode, Retry.NEVER)
                    }

                ErrorAction.TryAsHls -> {
                    triedHls = true
                    resolvedType = StreamType.HLS
                    reloadCurrent()
                }

                ErrorAction.RetryNetwork -> onAddressFailed(PlaybackError.NO_CONNECTION, errorCode, Retry.TRANSIENT)

                // Live servers close connections now and then; once the channel has played, that
                // is an interruption like a live stream that ended, and shares its limit.
                ErrorAction.Disconnected ->
                    if (hasBeenReady) {
                        interrupted(PlaybackError.NO_CONNECTION, errorCode, liveEnds, recovery.liveEndReconnects)
                    } else {
                        onAddressFailed(PlaybackError.NO_CONNECTION, errorCode, Retry.TRANSIENT)
                    }

                is ErrorAction.ServerBusy ->
                    onAddressFailed(PlaybackError.SERVER_BUSY, errorCode, Retry.TRANSIENT, minDelayMs = action.waitMs)

                is ErrorAction.Fail -> onAddressFailed(
                    action.error,
                    errorCode,
                    if (action.retrySameAddress) retryFor(action.error) else Retry.NEVER,
                    minDelayMs = if (action.error == PlaybackError.ACCESS_DENIED) recovery.accessDeniedDelayMs else 0,
                )
            }
        }

        override fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float) {
            if (!loadActive || width <= 0 || height <= 0) return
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

    /** Retrying the same address cannot help a stream this device cannot play. */
    private fun retryFor(error: PlaybackError): Retry = when (error) {
        PlaybackError.UNSUPPORTED_STREAM, PlaybackError.PROTECTED_STREAM -> Retry.NEVER
        PlaybackError.NO_CONNECTION -> Retry.TRANSIENT
        PlaybackError.CHANNEL_UNAVAILABLE, PlaybackError.STREAM_ENDED, PlaybackError.PLAYBACK_FAILED -> Retry.ONCE
        PlaybackError.UNSTABLE_CONNECTION, PlaybackError.VIDEO_FROZEN, PlaybackError.SERVER_BUSY -> Retry.TRANSIENT
        PlaybackError.ACCESS_DENIED, PlaybackError.NOT_AUTHORIZED, PlaybackError.UNEXPECTED_RESPONSE -> Retry.ONCE
        PlaybackError.REGION_BLOCKED -> Retry.NEVER
    }

    private companion object {
        const val MAX_REMEMBERED = 256
        const val NANOS_PER_MILLI = 1_000_000L
        const val MILLIS_PER_SECOND = 1_000L

        /** Below this frame rate the picture counts as a still image, not as moving video. */
        const val MIN_MOVING_FPS = 2L

        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_GONE = 410
        const val HTTP_TOO_MANY_REQUESTS = 429
        val HTTP_SERVER_ERRORS = 500..599

        /** How a stream refuses a signed address that has expired or was never valid. */
        val SIGNATURE_REFUSALS = setOf(HTTP_UNAUTHORIZED, HTTP_FORBIDDEN, HTTP_NOT_FOUND, HTTP_GONE)
    }
}
