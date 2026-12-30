package tv.zumros.app.core.speech

import kotlinx.coroutines.flow.Flow

/**
 * The device's own speech service, which writes down what the viewer says. The app never sees the
 * sound: it gets words, and keeps none of them.
 */
interface Dictation {
    /** Whether the device has a speech service; without one nothing of it is shown. */
    val available: Boolean

    /** Whether the viewer lets the app use the microphone. */
    val allowed: Boolean

    /**
     * Listens to one message while it is collected, on the main thread: [Heard.Listening], then
     * the words so far whenever they change, and [Heard.Done] or [Heard.Failed] at the end.
     * [Heard.Opening] in between: what was listening heard nothing and gave up, another opens.
     */
    fun listen(): Flow<Heard>

    /** The viewer has finished speaking: what was said so far becomes the message. */
    fun finish()
}

sealed interface Heard {
    /** [code]: why the service before gave up, by its own number. */
    data class Opening(val code: Int? = null) : Heard
    data object Listening : Heard
    data class Words(val text: String) : Heard
    data class Done(val text: String) : Heard

    /** [code] is the speech service's own number for what went wrong, where it gave one. */
    data class Failed(val problem: DictationProblem, val code: Int? = null) : Heard
}

enum class DictationProblem { NOT_ALLOWED, NOTHING_HEARD, OFFLINE, NOT_WORKING }
