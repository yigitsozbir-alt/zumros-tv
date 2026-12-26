package tv.zumros.app.core.speech

import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A speech service that hears what the test says. */
class FakeDictation(override var available: Boolean = true, override var allowed: Boolean = true) : Dictation {
    var starts = 0
    var finishes = 0
    private var ear: ProducerScope<Heard>? = null

    val listening: Boolean get() = ear != null

    override fun listen(): Flow<Heard> = callbackFlow {
        starts++
        ear = this
        awaitClose { ear = null }
    }

    override fun finish() {
        finishes++
    }

    fun hears(vararg heard: Heard) = heard.forEach { requireNotNull(ear) { "nobody listens" }.trySend(it) }

    /** The service goes away without a word. */
    fun breaksOff() {
        requireNotNull(ear).close()
    }
}
