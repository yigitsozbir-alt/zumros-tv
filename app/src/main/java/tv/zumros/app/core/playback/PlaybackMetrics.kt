package tv.zumros.app.core.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Local, debug-only playback measurements. Nothing here is persisted or transmitted,
 * and log lines never contain stream or playlist URLs.
 */
class PlaybackMetrics(
    private val clock: () -> Long,
    private val processStartMs: Long?,
    private val log: (String) -> Unit,
    private val maxSwitchSamples: Int = 20,
) {
    data class Snapshot(
        val startupToFirstFrameMs: Long? = null,
        val lastSwitchMs: Long? = null,
        val medianSwitchMs: Long? = null,
        val switchSampleCount: Int = 0,
        val rebufferCount: Int = 0,
        val rebufferTotalMs: Long = 0,
        val droppedFrames: Long = 0,
        val errorCount: Int = 0,
        val lastError: String? = null,
        val decoderName: String? = null,
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
        val videoBitrate: Int = 0,
        val bandwidthEstimateBps: Long = 0,
    )

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    private var expectStartupFrame = false
    private var startupRecorded = false
    private var switchRequestedAt: Long? = null
    private var rebufferStartedAt: Long? = null
    private val switchSamples = ArrayDeque<Long>()

    /** Call when the app resumes the last channel at launch, so its first frame counts as startup. */
    fun expectStartupFrame() {
        if (!startupRecorded) expectStartupFrame = true
    }

    fun onSwitchRequested() {
        switchRequestedAt = clock()
    }

    fun onFirstFrame(label: String?) {
        val now = clock()
        if (expectStartupFrame && !startupRecorded && processStartMs != null) {
            val startup = now - processStartMs
            startupRecorded = true
            expectStartupFrame = false
            _snapshot.update { it.copy(startupToFirstFrameMs = startup) }
            log("startup_to_first_frame_ms=$startup")
        }
        val requestedAt = switchRequestedAt ?: return
        switchRequestedAt = null
        val latency = now - requestedAt
        switchSamples.addLast(latency)
        while (switchSamples.size > maxSwitchSamples) switchSamples.removeFirst()
        val median = median(switchSamples)
        _snapshot.update {
            it.copy(lastSwitchMs = latency, medianSwitchMs = median, switchSampleCount = switchSamples.size)
        }
        log("channel_switch_ms=$latency median_ms=$median samples=${switchSamples.size} channel=${label ?: "?"}")
    }

    fun onRebufferStarted() {
        if (rebufferStartedAt != null) return
        rebufferStartedAt = clock()
        _snapshot.update { it.copy(rebufferCount = it.rebufferCount + 1) }
        log("rebuffer_started count=${_snapshot.value.rebufferCount}")
    }

    fun onRebufferEnded() {
        val startedAt = rebufferStartedAt ?: return
        rebufferStartedAt = null
        val duration = clock() - startedAt
        _snapshot.update { it.copy(rebufferTotalMs = it.rebufferTotalMs + duration) }
        log("rebuffer_ended duration_ms=$duration total_ms=${_snapshot.value.rebufferTotalMs}")
    }

    fun onPlaybackStopped() {
        onRebufferEnded()
        switchRequestedAt = null
        expectStartupFrame = false
    }

    fun onDroppedFrames(count: Int) {
        if (count <= 0) return
        _snapshot.update { it.copy(droppedFrames = it.droppedFrames + count) }
        log("dropped_frames=$count total=${_snapshot.value.droppedFrames}")
    }

    fun onError(error: PlaybackError, errorCode: Int?) {
        val description = if (errorCode != null) "$error ($errorCode)" else error.name
        _snapshot.update { it.copy(errorCount = it.errorCount + 1, lastError = description) }
        log("playback_error category=$error code=${errorCode ?: "none"}")
    }

    /** [address] is the one about to load, from 1; addresses are never logged. */
    fun onRecoveryAttempt(address: Int, addresses: Int, cause: PlaybackError) {
        log("recovery_attempt address=$address/$addresses cause=$cause")
    }

    fun onDecoderInitialized(decoderName: String) {
        _snapshot.update { it.copy(decoderName = decoderName) }
        log("video_decoder=$decoderName")
    }

    fun onVideoFormatChanged(width: Int, height: Int, bitrate: Int) {
        _snapshot.update { it.copy(videoWidth = width, videoHeight = height, videoBitrate = bitrate) }
        log("video_format=${width}x$height bitrate=$bitrate")
    }

    fun onBandwidthEstimate(bitsPerSecond: Long) {
        _snapshot.update { it.copy(bandwidthEstimateBps = bitsPerSecond) }
    }

    private fun median(values: Collection<Long>): Long {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
