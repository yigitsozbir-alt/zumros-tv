package tv.zumros.app.speech

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test
import tv.zumros.app.core.speech.DictationProblem

class SpeechProblemTest {

    @Test
    fun `each error of the speech service is told as what the viewer can do about it`() {
        val told = (1..15).associateWith { problemOf(it, allowed = true) }
        assertEquals(setOf(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH), told.filterValues { it == DictationProblem.NOTHING_HEARD }.keys)
        assertEquals(setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT), told.filterValues { it == DictationProblem.OFFLINE }.keys)
        assertEquals("a refusal although the app is allowed is the service's own", emptySet<Int>(), told.filterValues { it == DictationProblem.NOT_ALLOWED }.keys)
        assertEquals(DictationProblem.NOT_ALLOWED, problemOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, allowed = false))
    }
}
