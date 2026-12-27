package tv.zumros.app.core.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a live connection waits for, by name: setting one again replaces it. For one thread only. */
internal class Timers(private val scope: CoroutineScope) {
    private val jobs = HashMap<String, Job>()

    operator fun contains(name: String): Boolean = name in jobs

    fun after(name: String, ms: Long, run: () -> Unit) {
        jobs.remove(name)?.cancel()
        jobs[name] = scope.launch {
            delay(ms)
            jobs.remove(name)
            run()
        }
    }

    fun cancel(name: String) {
        jobs.remove(name)?.cancel()
    }

    fun cancelAll() {
        jobs.values.forEach(Job::cancel)
        jobs.clear()
    }
}
