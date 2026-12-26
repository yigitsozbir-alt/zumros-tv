package tv.zumros.app.playback

import android.content.Context
import android.os.Handler
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.extractor.DefaultExtractorsFactory
import okhttp3.Call
import tv.zumros.app.core.playback.PlaybackEngine
import tv.zumros.app.core.playback.PlaybackEvents
import tv.zumros.app.core.playback.PlaybackSource
import tv.zumros.app.core.playback.PlaybackTuning
import tv.zumros.app.core.playback.StreamFailure
import tv.zumros.app.core.playback.StreamFailures
import tv.zumros.app.core.playback.StreamType

/** The user agent of a stream whose playlist entry names none; its signer sends the same one. */
@OptIn(UnstableApi::class)
fun streamUserAgent(context: Context): String = Util.getUserAgent(context, USER_AGENT_APP_NAME)

private const val USER_AGENT_APP_NAME = "ZUMROS TV"

/**
 * The one ExoPlayer instance. Channel switches reuse it through [load]; only
 * [PlayerController] creates and releases it.
 */
@OptIn(UnstableApi::class)
class ExoPlaybackEngine(
    private val context: Context,
    private val callFactory: Call.Factory,
    tuning: PlaybackTuning,
    initialBitrateEstimate: Long?,
    private val events: PlaybackEvents,
) : PlaybackEngine {

    private val defaultUserAgent = streamUserAgent(context)
    private val extractorsFactory = DefaultExtractorsFactory()
    private val defaultUpstream = upstreamFactory(emptyMap())
    private val defaultHlsFactory = HlsMediaSource.Factory(defaultUpstream)
    private val defaultProgressiveFactory = ProgressiveMediaSource.Factory(defaultUpstream, extractorsFactory)

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> events.onBuffering()
                Player.STATE_READY -> events.onReady()
                // A live HLS window, or a live MPEG-TS stream (no length, no duration), has no end of its own.
                Player.STATE_ENDED -> events.onEnded(live = player.isCurrentMediaItemLive || player.duration == C.TIME_UNSET)
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            events.onPlayingChanged(isPlaying)
        }

        override fun onPlayerError(error: PlaybackException) {
            events.onError(error.errorCode, failureOf(error))
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            events.onVideoSizeChanged(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.groups.isEmpty()) return
            events.onTracksChanged(hasVideo = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
        }

        override fun onRenderedFirstFrame() {
            events.onFirstFrameRendered(acknowledgedLoad)
        }
    }

    /** The load whose marker has reached this thread; see [markLoad]. Application thread only. */
    private var acknowledgedLoad = 0L

    /** The load the renderers work on; written on the playback thread. */
    @Volatile
    private var renderingLoad = 0L

    // Playback thread only: frames shown since countingSinceNs, for the current load.
    private var countedLoad = -1L
    private var countedFrames = 0
    private var countingSinceNs = 0L

    /**
     * Counts the frames about to be shown, on the playback thread, and reports them about once a
     * second; the controller's frozen-picture check needs no polling. Not called in tunneled mode,
     * which this player doesn't use: there the check stays off, as no report ever arrives.
     */
    private val frameListener = VideoFrameMetadataListener { _, _, _, _ ->
        val load = renderingLoad
        val now = System.nanoTime()
        if (load != countedLoad) {
            countedLoad = load
            countedFrames = 0
            countingSinceNs = now
        }
        countedFrames++
        val elapsedNs = now - countingSinceNs
        if (elapsedNs >= FRAME_REPORT_INTERVAL_NS) {
            val frames = countedFrames
            countedFrames = 0
            countingSinceNs = now
            applicationHandler.post { events.onVideoFramesRendered(load, frames, elapsedNs / NANOS_PER_MILLI) }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            events.onDecoderInitialized(decoderName)
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            events.onVideoFormatChanged(format.width, format.height, format.bitrate)
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            events.onDroppedFrames(droppedFrames)
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            events.onBandwidthEstimate(bitrateEstimate)
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(context, renderersFactory(context))
        .setLoadControl(loadControl(tuning))
        .setBandwidthMeter(bandwidthMeter(context, initialBitrateEstimate))
        .setAudioAttributes(AUDIO_ATTRIBUTES, /* handleAudioFocus = */ true)
        .setHandleAudioBecomingNoisy(true)
        .build()
        .also {
            it.addListener(playerListener)
            it.addAnalyticsListener(analyticsListener)
            it.setVideoFrameMetadataListener(frameListener)
            it.playWhenReady = true
        }

    private val applicationHandler = Handler(player.applicationLooper)

    override fun load(source: PlaybackSource) {
        player.setMediaSource(mediaSource(source))
        player.repeatMode = if (source.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.playWhenReady = true
        player.prepare()
        markLoad(source.load)
    }

    /**
     * A first-frame event of the previous load can still be queued on the application thread
     * after [load]. The playback thread handles this marker after the new source, when the old
     * one can render nothing more, and then queues the acknowledgement behind any such event.
     */
    private fun markLoad(load: Long) {
        player.createMessage { _, _ ->
            renderingLoad = load
            applicationHandler.post { acknowledgedLoad = load }
        }
            .setLooper(player.playbackLooper)
            .send()
    }

    override fun reloadAtLiveEdge() {
        player.seekToDefaultPosition()
        player.prepare()
    }

    // STATE_IDLE maps to no event, so stopping reports nothing.
    override fun stop() {
        player.stop()
    }

    override fun setVideoOutput(output: Any) {
        if (output is SurfaceView) player.setVideoSurfaceView(output)
    }

    override fun clearVideoOutput(output: Any) {
        if (output is SurfaceView) player.clearVideoSurfaceView(output)
    }

    // Paused for the speech service, a live channel would fall behind with every message said.
    override fun quiet(on: Boolean) {
        player.volume = if (on) 0f else 1f
        player.setAudioAttributes(AUDIO_ATTRIBUTES, /* handleAudioFocus = */ !on)
    }

    override fun release() {
        applicationHandler.removeCallbacksAndMessages(null)
        player.clearVideoFrameMetadataListener(frameListener)
        player.removeListener(playerListener)
        player.removeAnalyticsListener(analyticsListener)
        player.release()
    }

    private fun mediaSource(source: PlaybackSource): MediaSource {
        val item = MediaItem.fromUri(source.url)
        if (source.headers.isEmpty()) {
            return when (source.type) {
                StreamType.HLS -> defaultHlsFactory.createMediaSource(item)
                else -> defaultProgressiveFactory.createMediaSource(item)
            }
        }
        val upstream = upstreamFactory(source.headers)
        return when (source.type) {
            StreamType.HLS -> HlsMediaSource.Factory(upstream).createMediaSource(item)
            else -> ProgressiveMediaSource.Factory(upstream, extractorsFactory).createMediaSource(item)
        }
    }

    /** Network loads go through the app's stream client (`HttpClients.stream`); `asset://` test streams through [DefaultDataSource]. */
    private fun upstreamFactory(headers: Map<String, String>): DataSource.Factory {
        val userAgent = headers.entries.firstOrNull { it.key.equals(USER_AGENT_HEADER, ignoreCase = true) }?.value
        val otherHeaders = headers.filterKeys { !it.equals(USER_AGENT_HEADER, ignoreCase = true) }
        val http = OkHttpDataSource.Factory(callFactory)
            .setUserAgent(userAgent ?: defaultUserAgent)
            .setDefaultRequestProperties(otherHeaders)
        return DefaultDataSource.Factory(context, http)
    }

    private companion object {
        val AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        const val USER_AGENT_HEADER = "User-Agent"
        const val NANOS_PER_MILLI = 1_000_000L
        const val FRAME_REPORT_INTERVAL_NS = 1_000_000_000L

        const val MAX_CAUSES = 8

        /** The HTTP status and `Retry-After` of a refused request, and whether a connection was dropped. */
        fun failureOf(error: PlaybackException): StreamFailure {
            var cause = error.cause
            var depth = 0
            while (cause != null && depth++ < MAX_CAUSES) {
                if (cause is HttpDataSource.InvalidResponseCodeException) {
                    return StreamFailures.of(cause, cause.responseCode, cause.headerFields)
                }
                cause = cause.cause
            }
            return StreamFailures.of(error.cause, httpStatus = null, headers = emptyMap())
        }

        fun renderersFactory(context: Context) = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(HardwareFirstCodecSelector)

        fun loadControl(tuning: PlaybackTuning) = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                tuning.minBufferMs,
                tuning.maxBufferMs,
                tuning.bufferForPlaybackMs,
                tuning.bufferForPlaybackAfterRebufferMs,
            )
            .setTargetBufferBytes(tuning.targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        fun bandwidthMeter(context: Context, initialBitrateEstimate: Long?) =
            DefaultBandwidthMeter.Builder(context)
                .apply { if (initialBitrateEstimate != null) setInitialBitrateEstimate(initialBitrateEstimate) }
                .build()
    }
}
