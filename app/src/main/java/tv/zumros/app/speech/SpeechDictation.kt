package tv.zumros.app.speech

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import tv.zumros.app.BuildConfig
import tv.zumros.app.core.speech.Dictation
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.Heard

/**
 * [Dictation] by Android's `SpeechRecognizer`: on a television the speech service is Google's as
 * a rule, and it listens to the microphone in the remote. The service hears and writes; this app
 * is told the words. All of it is for the main thread, as Android asks.
 */
class SpeechDictation(
    private val context: Context,
    /** The services to ask, one after another; null is the one chosen in Android's settings. */
    private val services: () -> List<ComponentName?> = {
        installed(context).let { if (it.isEmpty()) it else listOf(null) + it }
    },
) : Dictation {

    private var recognizer: SpeechRecognizer? = null

    override val available: Boolean get() = services().isNotEmpty()

    override val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun listen(): Flow<Heard> = callbackFlow {
        val left = services().toMutableList()

        fun end(heard: Heard) {
            trySend(heard)
            close()
        }

        // The chosen service may be none, or one that does not work here: another may.
        fun askNext(lastCode: Int? = null) {
            recognizer?.destroy()
            recognizer = null
            if (left.isEmpty()) return end(Heard.Failed(DictationProblem.NOT_WORKING, lastCode))
            val service = left.removeAt(0)
            val asked = if (service == null) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context, service)
            }
            recognizer = asked
            asked.setRecognitionListener(
                object : WordsListener() {
                    private var opened = false

                    /** A service that was given up can still call: of this message it has nothing to say. */
                    private val current: Boolean get() = recognizer === asked

                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!current) return
                        opened = true
                        trySend(Heard.Listening)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (current) wordsIn(partialResults)?.let { trySend(Heard.Words(it)) }
                    }

                    override fun onResults(results: Bundle?) {
                        if (current) end(Heard.Done(wordsIn(results).orEmpty()))
                    }

                    override fun onError(error: Int) {
                        if (!current) return
                        val problem = problemOf(error, allowed)
                        if (BuildConfig.DEBUG) Log.i(TAG, "speech service: error $error, $problem, ${left.size} more to ask")
                        if (!opened && problem == DictationProblem.NOT_WORKING) {
                            askNext(error)
                        } else {
                            end(Heard.Failed(problem, error))
                        }
                    }
                },
            )
            try {
                asked.startListening(request())
            } catch (_: SecurityException) {
                // Before Android 12 the app itself binds the service, and some do not let it.
                askNext()
            }
        }

        askNext()
        awaitClose {
            recognizer?.destroy()
            recognizer = null
        }
    }

    override fun finish() {
        recognizer?.stopListening()
    }

    private fun request() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    private abstract class WordsListener : RecognitionListener {
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val TAG = "ZumrosSpeech"
        const val LANGUAGE = "tr-TR"

        fun installed(context: Context): List<ComponentName> =
            context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }

        fun wordsIn(results: Bundle?): String? =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }
}

/** [allowed]: this app may use the microphone, so a refusal is the speech service's own trouble. */
internal fun problemOf(error: Int, allowed: Boolean): DictationProblem = when (error) {
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> DictationProblem.NOTHING_HEARD
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> DictationProblem.OFFLINE
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> if (allowed) DictationProblem.NOT_WORKING else DictationProblem.NOT_ALLOWED
    else -> DictationProblem.NOT_WORKING
}
