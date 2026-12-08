package tv.zumros.app.core.playback

/**
 * Buffer configuration derived from the device's per-app heap limit. ExoPlayer allocates
 * its buffer on the Java heap, so the byte cap is a fraction of that limit.
 *
 * The duration values are untuned starting points, deliberately below Media3's
 * defaults; they are to be replaced with values measured on the MITV-AXTU0
 * (see docs/architecture.md, tuning log).
 */
data class PlaybackTuning(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Int,
    val memoryClassMb: Int,
    val lowRamDevice: Boolean,
) {
    companion object {
        private const val MIB = 1024 * 1024

        fun forDevice(memoryClassMb: Int, isLowRamDevice: Boolean): PlaybackTuning {
            val heapBytes = memoryClassMb.coerceAtLeast(1).toLong() * MIB
            return if (isLowRamDevice) {
                PlaybackTuning(
                    minBufferMs = 10_000,
                    maxBufferMs = 20_000,
                    bufferForPlaybackMs = 1_500,
                    bufferForPlaybackAfterRebufferMs = 3_000,
                    targetBufferBytes = (heapBytes / 6).coerceIn(12L * MIB, 32L * MIB).toInt(),
                    memoryClassMb = memoryClassMb,
                    lowRamDevice = true,
                )
            } else {
                PlaybackTuning(
                    minBufferMs = 15_000,
                    maxBufferMs = 30_000,
                    bufferForPlaybackMs = 1_500,
                    bufferForPlaybackAfterRebufferMs = 3_000,
                    targetBufferBytes = (heapBytes / 4).coerceIn(16L * MIB, 64L * MIB).toInt(),
                    memoryClassMb = memoryClassMb,
                    lowRamDevice = false,
                )
            }
        }
    }
}
