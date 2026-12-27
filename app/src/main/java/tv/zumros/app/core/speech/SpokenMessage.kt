package tv.zumros.app.core.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import tv.zumros.app.core.watch.spokenInto

/** A message said instead of typed, as far as it has come. */
data class Spoken(
    val phase: SpokenPhase = SpokenPhase.OFF,
    /** The message by now, with what was typed before it. */
    val text: String = "",
    val problem: DictationProblem? = null,
    /** The speech service's own number for the problem: nobody can read a log on a television. */
    val code: Int? = null,
)

enum class SpokenPhase {
    OFF,

    /** Android asks the viewer whether the app may use the microphone. */
    ASKING,

    /** The speech service is opening the microphone. */
    OPENING,
    LISTENING,

    /** The viewer has finished; the last words are still being written. */
    WRITING,
    HEARD,
    FAILED,
    ;

    /** The speech service is at work. */
    val open: Boolean get() = this == OPENING || this == LISTENING || this == WRITING
}

/**
 * One message at a time, said instead of typed. The speech service is whatever the device has:
 * one that never opens, never comes to an end or gives up after words were heard must not leave
 * the viewer in front of a page that waits. While it is at work the channel is [quiet], or the
 * commentator would be written down too.
 */
class SpokenMessage(
    private val scope: CoroutineScope,
    private val dictation: Dictation,
    private val quiet: (Boolean) -> Unit,
) {
    private val _state = MutableStateFlow(Spoken())
    val state: StateFlow<Spoken> = _state.asStateFlow()

    private var listening: Job? = null
    private var limit: Job? = null
    private var typed = ""
    private var said = ""
    private var refusal: Int? = null

    /** Android asks for the microphone; [start] or [refuse] follows with the viewer's answer. */
    fun ask(typed: String) {
        halt()
        show(Spoken(SpokenPhase.ASKING, typed))
    }

    fun refuse() {
        halt()
        show(Spoken(SpokenPhase.FAILED, _state.value.text, DictationProblem.NOT_ALLOWED))
    }

    /** Listens; what is said goes on after [typed]. */
    fun start(typed: String) {
        halt()
        this.typed = typed
        said = ""
        refusal = null
        opening()
        listening = scope.launch {
            dictation.listen()
                .transformWhile { heard ->
                    emit(heard)
                    heard !is Heard.Done && heard !is Heard.Failed
                }
                .collect(::onHeard)
            // It broke off without saying how it ended.
            end(said, DictationProblem.NOT_WORKING)
        }
    }

    /** The viewer has finished speaking. */
    fun finish() {
        val now = _state.value
        if (now.phase != SpokenPhase.OPENING && now.phase != SpokenPhase.LISTENING) return
        show(now.copy(phase = SpokenPhase.WRITING))
        within(WRITE_MS) { end(said, DictationProblem.NOTHING_HEARD) }
        dictation.finish()
    }

    /** The viewer has gone elsewhere: nothing more is listened to. */
    fun stop() {
        halt()
        show(Spoken())
    }

    private fun onHeard(heard: Heard) {
        when (heard) {
            is Heard.Opening -> {
                refusal = heard.code ?: refusal
                if (_state.value.phase == SpokenPhase.LISTENING) opening()
            }
            Heard.Listening -> hearing()
            is Heard.Words -> {
                said = heard.text
                hearing()
            }
            is Heard.Done -> end(heard.text.ifBlank { said }, DictationProblem.NOTHING_HEARD)
            is Heard.Failed -> end(said, heard.problem, heard.code)
        }
    }

    private fun opening() {
        show(Spoken(SpokenPhase.OPENING, typed))
        within(OPEN_MS) { end("", DictationProblem.NOT_WORKING, refusal) }
    }

    private fun hearing() {
        val now = _state.value
        if (now.phase == SpokenPhase.OPENING) within(LISTEN_MS, ::finish)
        show(Spoken(if (now.phase == SpokenPhase.WRITING) now.phase else SpokenPhase.LISTENING, spokenInto(typed, said)))
    }

    /** Whatever was heard stays, however the service ended; [otherwise] is told when it was nothing. */
    private fun end(heard: String, otherwise: DictationProblem, code: Int? = null) {
        if (!_state.value.phase.open) return
        halt()
        show(
            if (heard.isBlank()) {
                Spoken(SpokenPhase.FAILED, typed, otherwise, code)
            } else {
                Spoken(SpokenPhase.HEARD, spokenInto(typed, heard))
            },
        )
    }

    private fun halt() {
        listening?.cancel()
        listening = null
        limit?.cancel()
        limit = null
    }

    private fun within(ms: Long, then: () -> Unit) {
        limit?.cancel()
        limit = scope.launch {
            delay(ms)
            then()
        }
    }

    private fun show(next: Spoken) {
        val wasOpen = _state.value.phase.open
        _state.value = next
        if (next.phase.open != wasOpen) quiet(next.phase.open)
    }

    private companion object {
        /** On a small stick a speech service may first have to start, and there may be two to ask. */
        const val OPEN_MS = 16_000L

        /** A match goes on behind the viewer: a service that takes the room for speech would never end. */
        const val LISTEN_MS = 60_000L
        const val WRITE_MS = 8_000L
    }
}
