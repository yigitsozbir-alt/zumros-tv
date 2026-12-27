package tv.zumros.app.speech

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.Spoken
import tv.zumros.app.core.speech.SpokenMessage
import tv.zumros.app.core.speech.SpokenPhase
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The app's side of Android's speech recognition, over the system's own binding, against a
 * speech service that hears a script. Whether a television's service and its remote hear a
 * voice, only the television shows.
 */
@RunWith(AndroidJUnit4::class)
class SpeechDictationTest {

    /** Android gives the microphone only to an app that is on screen. */
    @get:Rule
    val onScreen = ActivityScenarioRule(ComponentActivity::class.java)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val quiet = CopyOnWriteArrayList<Boolean>()
    private lateinit var message: SpokenMessage

    private val scripted = ComponentName(context, ScriptedSpeechService::class.java)
    private val missing = ComponentName(context, "tv.zumros.app.speech.NoSuchService")

    @Before
    fun setUp() {
        ScriptedSpeechService.reset()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { if (::message.isInitialized) message.stop() }
        scope.cancel()
        ScriptedSpeechService.reset()
    }

    private fun speak(vararg services: ComponentName, andThen: () -> Unit = {}) {
        val dictation = SpeechDictation(context) { services.toList() }
        assertTrue(dictation.available && dictation.allowed)
        instrumentation.runOnMainSync {
            message = SpokenMessage(scope, dictation) { quiet += it }
            message.start("")
            andThen()
        }
    }

    private fun await(what: String, matches: (Spoken) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (!matches(message.state.value)) {
            val now = message.state.value
            check(now.phase != SpokenPhase.FAILED && SystemClock.uptimeMillis() < deadline) { "$what: $now; ${speechLog()}" }
            Thread.sleep(POLL_MS)
        }
    }

    /** What the service and Android's side of it logged last: a build server shows little else. */
    private fun speechLog(): String {
        val log = instrumentation.uiAutomation.executeShellCommand(
            "logcat -d -v time -s ScriptedSpeech ZumrosSpeech SpeechRecognizer RecognitionService ServiceConnector.Impl",
        )
        val line = Regex("""\S+ \d+:\d+:(\S+) ./(\S+?) *\( *\d+\): (.{0,34}).*""")
        return ParcelFileDescriptor.AutoCloseInputStream(log).bufferedReader().readLines()
            .mapNotNull(line::matchEntire)
            .takeLast(LOG_LINES)
            .joinToString("; ") { it.destructured.let { (time, tag, text) -> "$time ${tag.take(6)} $text" } }
    }

    @Test
    fun whatTheServiceHearsIsTheMessage() {
        speak(scripted)
        await("the words") { it.phase == SpokenPhase.LISTENING && it.text == "Çayı koydum seni bekliyorum" }
        assertEquals(listOf("tr-TR"), ScriptedSpeechService.languages.toList())
        instrumentation.runOnMainSync { message.finish() }
        await("the message") { it == Spoken(SpokenPhase.HEARD, "Çayı koydum seni bekliyorum") }
        assertEquals(listOf(true, false), quiet.toList())
    }

    @Test
    fun aServiceThatIsNotThereIsPassedOverForTheNext() {
        // Android 14 says nothing to the app about it.
        speak(missing, scripted)
        await("the next service") { it.phase == SpokenPhase.LISTENING && it.text.isNotEmpty() }
        instrumentation.runOnMainSync { message.finish() }
        await("the message") { it.phase == SpokenPhase.HEARD }
    }

    @Test
    fun aServiceThatKeptSilentIsNotWaitedForAtTheNextMessage() {
        speak(missing, scripted)
        await("the next service") { it.phase == SpokenPhase.LISTENING }
        val again = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            message.stop()
            message.start("")
        }
        await("the service that answered") { it.phase == SpokenPhase.LISTENING }
        val waited = SystemClock.uptimeMillis() - again
        assertTrue("it took $waited ms, as long as the silent one is given", waited < 5_000)
    }

    /** Ten times: Android closes a message and opens the next in an order that differs by chance. */
    @Test
    fun aMessageOpenedAsTheLastOneClosesIsHeardEveryTime() {
        speak(scripted)
        await("the first message") { it.phase == SpokenPhase.LISTENING }
        repeat(10) { round ->
            val again = SystemClock.uptimeMillis()
            instrumentation.runOnMainSync {
                message.stop()
                message.start("")
            }
            await("message ${round + 2}") { it.phase == SpokenPhase.LISTENING }
            val waited = SystemClock.uptimeMillis() - again
            assertTrue("message ${round + 2} took $waited ms; ${speechLog()}", waited < 5_000)
        }
    }

    @Test
    fun aServiceThatIsBusyOrGoneForAMomentIsAskedAgain() {
        ScriptedSpeechService.firstRefusals +=
            listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
        speak(scripted)
        await("the service, free again") { it.phase == SpokenPhase.LISTENING }
        assertEquals(3, ScriptedSpeechService.languages.size)
    }

    @Test
    fun aServiceThatStaysBusyIsGivenUpWithItsReason() {
        ScriptedSpeechService.refusal = SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        speak(scripted)
        await("the end") { it.phase == SpokenPhase.FAILED }
        assertEquals("asked once and three times again", 4, ScriptedSpeechService.languages.size)
        assertEquals(DictationProblem.NOT_WORKING, message.state.value.problem)
        assertEquals(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, message.state.value.code)
        assertEquals(listOf(true, false), quiet.toList())
    }

    @Test
    fun whoeverHasFinishedIsNotListenedToByAnotherService() {
        speak(missing, scripted) { message.finish() }
        await("the end") { it.phase == SpokenPhase.FAILED }
        assertEquals(DictationProblem.NOTHING_HEARD, message.state.value.problem)
        assertEquals("no microphone opened after it", emptyList<String?>(), ScriptedSpeechService.languages.toList())
        assertEquals(listOf(true, false), quiet.toList())
    }

    @Test
    fun withNoServiceThatWorksTheViewerIsToldSo() {
        speak(missing)
        await("the end") { it.phase == SpokenPhase.FAILED }
        assertEquals(DictationProblem.NOT_WORKING, message.state.value.problem)
        assertEquals(listOf(true, false), quiet.toList())
    }

    @Test
    fun theServicesOwnReasonReachesTheViewer() {
        ScriptedSpeechService.refusal = SpeechRecognizer.ERROR_NETWORK
        speak(scripted, scripted)
        await("the end") { it.phase == SpokenPhase.FAILED }
        assertEquals(DictationProblem.OFFLINE, message.state.value.problem)
        assertEquals(SpeechRecognizer.ERROR_NETWORK, message.state.value.code)
        assertEquals("another service has no other network", 1, ScriptedSpeechService.languages.size)
    }

    @Test
    fun leavingClosesTheMicrophoneAtOnceAndTheNextMessageIsHeard() {
        speak(scripted)
        await("the first words") { it.text.isNotEmpty() }
        instrumentation.runOnMainSync { message.stop() }
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (ScriptedSpeechService.cancels == 0) {
            check(SystemClock.uptimeMillis() < deadline) { "the service still listens" }
            Thread.sleep(POLL_MS)
        }
        assertEquals(Spoken(), message.state.value)

        instrumentation.runOnMainSync { message.start("") }
        await("the words said again") { it.text == "Çayı koydum seni bekliyorum" }
    }

    @Test
    fun aDeviceWithoutASpeechServiceOffersNoneOfIt() {
        assertFalse(SpeechDictation(context) { emptyList() }.available)
    }

    @Test
    fun theScriptIsNeverTakenForAServiceOfTheDevice() {
        val listed = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        assertTrue(listed.any { it.serviceInfo.name == scripted.className })
        assertFalse(speechServices(context).any { it.packageName == context.packageName })
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val POLL_MS = 50L
        const val LOG_LINES = 14
    }
}
