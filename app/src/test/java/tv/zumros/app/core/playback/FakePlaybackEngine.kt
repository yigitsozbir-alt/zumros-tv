package tv.zumros.app.core.playback

class FakePlaybackEngine : PlaybackEngine {
    val loads = mutableListOf<PlaybackSource>()
    val outputs = mutableListOf<Any>()
    var liveEdgeReloads = 0
    var stops = 0
    var released = false
    var quiet = false

    override fun load(source: PlaybackSource) {
        check(!released) { "load after release" }
        loads += source
    }

    override fun reloadAtLiveEdge() {
        liveEdgeReloads++
    }

    override fun stop() {
        stops++
    }

    override fun setVideoOutput(output: Any) {
        outputs += output
    }

    override fun clearVideoOutput(output: Any) {
        outputs -= output
    }

    override fun quiet(on: Boolean) {
        check(!released) { "quiet after release" }
        quiet = on
    }

    override fun release() {
        released = true
    }
}

class FakePlaybackEngineFactory : PlaybackEngineFactory {
    val engines = mutableListOf<FakePlaybackEngine>()
    val seeds = mutableListOf<Long?>()
    lateinit var events: PlaybackEvents

    val current: FakePlaybackEngine get() = engines.last()

    /** The current load shows its first video frame. */
    fun firstFrame() = events.onFirstFrameRendered(current.loads.last().load)

    /** The current load rendered [count] frames in the last [elapsedMs]. */
    fun frames(count: Int = 25, elapsedMs: Long = 1_000) =
        events.onVideoFramesRendered(current.loads.last().load, count, elapsedMs)

    override fun create(events: PlaybackEvents, initialBitrateEstimate: Long?): PlaybackEngine {
        this.events = events
        seeds += initialBitrateEstimate
        return FakePlaybackEngine().also { engines += it }
    }
}
