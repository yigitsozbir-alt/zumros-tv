package tv.zumros.app.core.playback

/** Counts events in a sliding time window, to bound how often a recovery repeats. */
internal class EventWindow(private val windowMs: Long) {
    private val times = ArrayDeque<Long>()

    /** Records an event at [now] and returns how many fall in the window, this one included. */
    fun add(now: Long): Int {
        prune(now)
        times.addLast(now)
        return times.size
    }

    fun count(now: Long): Int {
        prune(now)
        return times.size
    }

    fun clear() = times.clear()

    private fun prune(now: Long) {
        while (times.isNotEmpty() && now - times.first() >= windowMs) times.removeFirst()
    }
}
