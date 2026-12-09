package tv.zumros.app.core.playback

/**
 * What the engine is asked to play: the type is always resolved, never [StreamType.UNKNOWN].
 * [load] identifies this load; frame events carry it, so a late frame of an earlier load
 * can't be taken for one of this load.
 */
data class PlaybackSource(
    val url: String,
    val type: StreamType,
    val loop: Boolean,
    val headers: Map<String, String> = emptyMap(),
    val load: Long = 0,
) {
    // The address can carry an Xtream sign-in, so it never reaches logs or crash reports.
    override fun toString(): String = "PlaybackSource(url=<redacted>, type=$type, loop=$loop, load=$load)"
}

/**
 * The single player instance. Implementations must be reusable across [load] calls:
 * switching channels never creates a new engine.
 */
interface PlaybackEngine {
    fun load(source: PlaybackSource)

    fun reloadAtLiveEdge()

    /**
     * Stops the current load. Nothing more is fetched or played for it, and the engine
     * reports none of its events until the next [load].
     */
    fun stop()

    /** [output] is a platform video surface; the engine keeps it until [clearVideoOutput]. */
    fun setVideoOutput(output: Any)

    fun clearVideoOutput(output: Any)

    fun release()
}

fun interface PlaybackEngineFactory {
    /** [initialBitrateEstimate] seeds adaptive track selection so HD variants start without ramping up. */
    fun create(events: PlaybackEvents, initialBitrateEstimate: Long?): PlaybackEngine
}

interface PlaybackEvents {
    fun onBuffering()
    fun onReady()
    fun onEnded()

    /** Reported once the stream's tracks are known: whether a video track is being played. */
    fun onTracksChanged(hasVideo: Boolean)

    /** The first video frame of the load [load] was shown. */
    fun onFirstFrameRendered(load: Long)
    fun onError(errorCode: Int)
    fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float)
    fun onDecoderInitialized(decoderName: String)
    fun onVideoFormatChanged(width: Int, height: Int, bitrate: Int)
    fun onDroppedFrames(count: Int)
    fun onBandwidthEstimate(bitsPerSecond: Long)
}
