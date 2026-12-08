package tv.zumros.app.core.channels

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Wrap-around step through a list of [size] channels; a negative [current] means none is tuned. */
fun stepChannelIndex(current: Int, delta: Int, size: Int): Int {
    if (size <= 0) return -1
    if (current !in 0 until size) return if (delta >= 0) 0 else size - 1
    return Math.floorMod(current + delta, size)
}

/**
 * Debounces channel up/down: the banner follows every key press, but a stream only
 * starts loading once presses settle, so zapping past channels costs no network or decoder work.
 */
class ChannelZapper(
    private val scope: CoroutineScope,
    private val settleDelayMs: Long,
    private val onSettled: (index: Int) -> Unit,
) {
    private var job: Job? = null

    var pendingIndex: Int? = null
        private set

    fun request(index: Int) {
        pendingIndex = index
        job?.cancel()
        job = scope.launch {
            delay(settleDelayMs)
            pendingIndex = null
            onSettled(index)
        }
    }

    fun commitNow(index: Int) {
        job?.cancel()
        job = null
        pendingIndex = null
        onSettled(index)
    }

    fun cancel() {
        job?.cancel()
        job = null
        pendingIndex = null
    }

    companion object {
        /** Untuned starting value; to be measured on the target device. */
        const val DEFAULT_SETTLE_DELAY_MS = 350L
    }
}
