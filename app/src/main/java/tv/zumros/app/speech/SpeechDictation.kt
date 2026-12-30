package tv.zumros.app.speech

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import tv.zumros.app.BuildConfig
import tv.zumros.app.core.speech.Dictation
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.Heard
import tv.zumros.app.core.speech.ServiceOrder

/**
 * [Dictation] by Android's `SpeechRecognizer`: on a television the speech service is Google's as
 * a rule, and it listens to the microphone in the remote. The service hears and writes; this app
 * is told the words. All of it is for the main thread, as Android asks.
 *
 * Android 14 tells the app nothing when it cannot reach a service, or when none is chosen in the
 * settings (`SpeechRecognizer.setRecognitionListener` waits for the connection itself). So the
 * services are named one by one, and one that stays silent is passed over.
 */
class SpeechDictation(
    private val context: Context,
    private val services: () -> List<ComponentName> = { speechServices(context) },
) : Dictation {

    private val order = ServiceOrder<ComponentName>()
    private var recognizer: SpeechRecognizer? = null
    private var letGoAt = 0L
    private var finished = false

    override val available: Boolean get() = services().isNotEmpty()

    override val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun listen(): Flow<Heard> = callbackFlow {
        finished = false
        Message(this).askNext()
        awaitClose(::letGo)
    }

    override fun finish() {
        finished = true
        recognizer?.stopListening()
    }

    private fun letGo() {
        recognizer?.destroy() ?: return
        recognizer = null
        letGoAt = SystemClock.uptimeMillis()
    }

    /** One message, for which the services are asked one after the other until one has heard it. */
    private inner class Message(private val viewer: ProducerScope<Heard>) {
        private val left = order.of(services()).toMutableList()
        private var next: Job? = null
        private var askedAgain = 0

        fun askNext(lastCode: Int? = null) {
            next?.cancel()
            letGo()
            if (left.isEmpty()) return end(Heard.Failed(DictationProblem.NOT_WORKING, lastCode))
            val service = left.removeAt(0)
            viewer.trySend(Heard.Opening(lastCode))
            val rest = letGoAt + (REST_MS shl askedAgain) - SystemClock.uptimeMillis()
            if (rest <= 0) return ask(service)
            next = viewer.launch {
                delay(rest)
                // Whoever has finished speaking wants no other microphone to open.
                if (finished) end(Heard.Failed(DictationProblem.NOTHING_HEARD)) else ask(service)
            }
        }

        private fun ask(service: ComponentName) {
            val asked = SpeechRecognizer.createSpeechRecognizer(context, service)
            recognizer = asked
            asked.setRecognitionListener(
                object : WordsListener() {
                    private var heard = false

                    /** A service that was given up can still call: of this message it has nothing to say. */
                    private val current: Boolean get() = recognizer === asked

                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!current) return
                        next?.cancel()
                        viewer.trySend(Heard.Listening)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val words = wordsIn(partialResults)
                        if (!current || words == null) return
                        next?.cancel()
                        heard = true
                        viewer.trySend(Heard.Words(words))
                    }

                    override fun onResults(results: Bundle?) {
                        if (!current) return
                        val words = wordsIn(results)
                        if (heard || words != null) order.worked(service) else order.failed(service)
                        end(Heard.Done(words.orEmpty()))
                    }

                    override fun onError(error: Int) {
                        if (!current) return
                        val problem = problemOf(error, allowed)
                        if (BuildConfig.DEBUG) Log.i(TAG, "speech service: error $error, $problem, ${left.size} more to ask")
                        val another = !heard && !finished
                        if (another && error in PASSING && askedAgain < ASK_AGAIN) {
                            askedAgain++
                            left.add(0, service)
                            return askNext(error)
                        }
                        if (!heard) order.failed(service)
                        if (another && problem == DictationProblem.NOT_WORKING) {
                            askNext(error)
                        } else {
                            end(Heard.Failed(problem, error))
                        }
                    }
                },
            )
            next = viewer.launch {
                delay(SILENT_MS)
                if (finished || left.isEmpty()) return@launch
                order.failed(service)
                // It may only have been slow to start: it is asked again after the others.
                left += service
                askNext()
            }
            try {
                asked.startListening(request())
            } catch (_: SecurityException) {
                // Before Android 12 the app itself binds the service, and some do not let it.
                askNext()
            }
        }

        private fun end(heard: Heard) {
            next?.cancel()
            viewer.trySend(heard)
            viewer.close()
        }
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

        /** For one service while there is another to ask. To be measured on the device. */
        const val SILENT_MS = 5_000L

        /**
         * Between letting a service go and asking the next. Android closes the last message while it
         * opens the new one: asked at once, it says now and then that the service is busy or gone.
         * Twice as long each time a service is asked again. To be measured on the device.
         */
        const val REST_MS = 250L
        const val ASK_AGAIN = 3

        /** Android 12 is the first to say that a service has gone. */
        @SuppressLint("InlinedApi")
        val PASSING = setOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)

        fun wordsIn(results: Bundle?): String? =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }
}

/** The device's speech services, the one chosen in Android's settings first. */
internal fun speechServices(context: Context): List<ComponentName> {
    // The SDK has no name for the setting; `SpeechRecognizer` reads it in the app's own process.
    val chosen = Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
        ?.let(ComponentName::unflattenFromString)
    return context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        // The debug build has one of its own, which hears a script and is asked by name only.
        .filter { it.packageName != context.packageName }
        .sortedByDescending { it == chosen }
}

/** [allowed]: this app may use the microphone, so a refusal is the speech service's own trouble. */
internal fun problemOf(error: Int, allowed: Boolean): DictationProblem = when (error) {
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> DictationProblem.NOTHING_HEARD
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> DictationProblem.OFFLINE
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> if (allowed) DictationProblem.NOT_WORKING else DictationProblem.NOT_ALLOWED
    else -> DictationProblem.NOT_WORKING
}
