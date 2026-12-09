package tv.zumros.app.core.playback

/**
 * How much of a stream is buffered before it starts ([startMs]) and before it resumes after
 * a stall ([afterStallMs]): a quicker channel start against fewer stalls on a weak connection.
 *
 * All three are candidates to compare on the MITV-AXTU0, not measured values. For HLS live
 * streams Media3 starts at no more than half the target live offset, whatever these say.
 */
enum class BufferProfile(val startMs: Int, val afterStallMs: Int) {
    /** The M1 values: the quickest start, the least cushion. */
    LOW_LATENCY(startMs = 1_500, afterStallMs = 3_000),

    /** The default: 3 s before a live TS channel starts, 5 s after a stall. */
    BALANCED(startMs = 3_000, afterStallMs = 5_000),

    /** For a connection that keeps stalling: a slower start, more cushion after a stall. */
    STABLE(startMs = 4_500, afterStallMs = 6_000),
    ;

    companion object {
        /** Accepts `stable`, `LOW_LATENCY` or `low-latency`; null for anything else. */
        fun named(name: String?): BufferProfile? {
            val normalized = name?.trim()?.uppercase()?.replace('-', '_') ?: return null
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

/**
 * Buffer configuration derived from the device's per-app heap limit and a [BufferProfile].
 * ExoPlayer allocates its buffer on the Java heap, so the byte cap is a fraction of that
 * limit; it does not depend on the profile, which only changes when playback starts.
 *
 * The values are untuned starting points, deliberately below Media3's defaults; they are to
 * be replaced with values measured on the MITV-AXTU0 (see docs/architecture.md, tuning log).
 */
data class PlaybackTuning(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Int,
    val memoryClassMb: Int,
    val lowRamDevice: Boolean,
    val profile: BufferProfile = BufferProfile.BALANCED,
) {
    companion object {
        private const val MIB = 1024 * 1024

        fun forDevice(
            memoryClassMb: Int,
            isLowRamDevice: Boolean,
            profile: BufferProfile = BufferProfile.BALANCED,
        ): PlaybackTuning {
            val heapBytes = memoryClassMb.coerceAtLeast(1).toLong() * MIB
            return if (isLowRamDevice) {
                PlaybackTuning(
                    minBufferMs = 10_000,
                    maxBufferMs = 20_000,
                    bufferForPlaybackMs = profile.startMs,
                    bufferForPlaybackAfterRebufferMs = profile.afterStallMs,
                    targetBufferBytes = (heapBytes / 6).coerceIn(12L * MIB, 32L * MIB).toInt(),
                    memoryClassMb = memoryClassMb,
                    lowRamDevice = true,
                    profile = profile,
                )
            } else {
                PlaybackTuning(
                    minBufferMs = 15_000,
                    maxBufferMs = 30_000,
                    bufferForPlaybackMs = profile.startMs,
                    bufferForPlaybackAfterRebufferMs = profile.afterStallMs,
                    targetBufferBytes = (heapBytes / 4).coerceIn(16L * MIB, 64L * MIB).toInt(),
                    memoryClassMb = memoryClassMb,
                    lowRamDevice = false,
                    profile = profile,
                )
            }
        }
    }
}
