package tv.zumros.app.speech

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A speech service that hears a script instead of a microphone, which an emulator lacks. The
 * tests and the UI showcase name it themselves (`--ez showcase true`); it answers no other app,
 * and release builds do not have it.
 */
class ScriptedSpeechService : RecognitionService() {

    private val handler = Handler(Looper.getMainLooper())

    /** Which instance was told what: Android makes a new one once nobody holds the last. */
    private fun log(told: String) = Log.i("ScriptedSpeech", "$told ${Integer.toHexString(hashCode())}")

    override fun onDestroy() {
        log("destroy")
        super.onDestroy()
    }

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        log("start")
        languages += recognizerIntent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        if (busy > 0) {
            busy--
            return listener.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        }
        refusal?.let { return listener.error(it) }
        listener.readyForSpeech(Bundle())
        script.forEachIndexed { index, words ->
            handler.postDelayed({ listener.partialResults(heard(words)) }, (index + 1) * WORD_MS)
        }
    }

    override fun onStopListening(listener: Callback) {
        log("stop")
        handler.removeCallbacksAndMessages(null)
        if (script.isEmpty()) listener.error(SpeechRecognizer.ERROR_NO_MATCH) else listener.results(heard(script.last()))
    }

    override fun onCancel(listener: Callback) {
        log("cancel")
        handler.removeCallbacksAndMessages(null)
        cancels++
    }

    private fun heard(words: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words))
    }

    companion object {
        private const val WORD_MS = 400L
        private val DEFAULT_SCRIPT = listOf("çayı", "çayı koydum", "çayı koydum seni bekliyorum")

        /** What is heard, as it grows; the last is the whole message. */
        @Volatile
        var script: List<String> = DEFAULT_SCRIPT

        /** The error the service answers with instead of opening. */
        @Volatile
        var refusal: Int? = null

        /** How many times it still says that it is busy, as with a message that is being closed. */
        @Volatile
        var busy = 0

        @Volatile
        var cancels = 0
            private set

        /** The language asked for, once for every message. */
        val languages = CopyOnWriteArrayList<String?>()

        fun reset() {
            script = DEFAULT_SCRIPT
            refusal = null
            busy = 0
            cancels = 0
            languages.clear()
        }
    }
}
