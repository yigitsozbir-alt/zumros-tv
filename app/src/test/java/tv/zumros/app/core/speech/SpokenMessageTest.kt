package tv.zumros.app.core.speech

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenMessageTest {

    private val dictation = FakeDictation()
    private val quiet = mutableListOf<Boolean>()

    private fun TestScope.message() = SpokenMessage(backgroundScope, dictation) { quiet += it }

    private fun TestScope.listening(typed: String = ""): SpokenMessage = message().also {
        it.start(typed)
        runCurrent()
        dictation.hears(Heard.Listening)
        runCurrent()
        assertEquals(SpokenPhase.LISTENING, it.now.phase)
    }

    private val SpokenMessage.now get() = state.value

    @Test
    fun theWordsAppearAsTheyAreSaidAndTheMessageStandsAtTheEnd() = runTest {
        val message = message()
        assertEquals(Spoken(), message.now)
        message.start("")
        assertEquals("the channel is quiet before the microphone opens", listOf(true), quiet)
        assertEquals(Spoken(SpokenPhase.OPENING), message.now)
        runCurrent()

        dictation.hears(Heard.Listening)
        runCurrent()
        assertEquals(Spoken(SpokenPhase.LISTENING), message.now)
        dictation.hears(Heard.Words("bu akşam"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.LISTENING, "Bu akşam"), message.now)
        dictation.hears(Heard.Words("bu akşam maç var"))
        runCurrent()
        assertEquals("Bu akşam maç var", message.now.text)

        dictation.hears(Heard.Done("bu akşam maç var mı"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.HEARD, "Bu akşam maç var mı"), message.now)
        assertEquals("and has its sound back", listOf(true, false), quiet)
        assertFalse(dictation.listening)
    }

    @Test
    fun whatIsSaidGoesOnAfterWhatWasTyped() = runTest {
        val message = listening("Hazırım.")
        assertEquals("Hazırım.", message.now.text)
        dictation.hears(Heard.Words("sen"))
        runCurrent()
        assertEquals("Hazırım. Sen", message.now.text)
        dictation.hears(Heard.Done("sen neredesin"))
        runCurrent()
        assertEquals("Hazırım. Sen neredesin", message.now.text)
    }

    @Test
    fun whoeverHasFinishedSaysSoAndTheLastWordsAreWaitedFor() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("geliyorum"))
        runCurrent()
        message.finish()
        assertEquals(1, dictation.finishes)
        assertEquals(Spoken(SpokenPhase.WRITING, "Geliyorum"), message.now)
        message.finish()
        assertEquals("a second press asks for nothing new", 1, dictation.finishes)

        dictation.hears(Heard.Words("geliyorum bekle"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.WRITING, "Geliyorum bekle"), message.now)
        assertEquals("still quiet: the service is at work", listOf(true), quiet)
        dictation.hears(Heard.Done("geliyorum bekle beni"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.HEARD, "Geliyorum bekle beni"), message.now)
    }

    @Test
    fun aServiceThatNeverAnswersTheEndLeavesTheWordsHeard() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("geliyorum"))
        runCurrent()
        message.finish()
        advanceTimeBy(8_001)
        assertEquals(Spoken(SpokenPhase.HEARD, "Geliyorum"), message.now)
        assertEquals(listOf(true, false), quiet)
        assertFalse(dictation.listening)
    }

    @Test
    fun aServiceThatNeverOpensIsGivenUp() = runTest {
        val message = message()
        message.start("Yarım")
        advanceTimeBy(15_999)
        assertEquals(SpokenPhase.OPENING, message.now.phase)
        advanceTimeBy(2)
        assertEquals(Spoken(SpokenPhase.FAILED, "Yarım", DictationProblem.NOT_WORKING), message.now)
        assertEquals(listOf(true, false), quiet)
        assertFalse(dictation.listening)
    }

    @Test
    fun aRoomThatNeverFallsSilentIsListenedToForAMinuteAtMost() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("gol"))
        advanceTimeBy(59_000)
        assertEquals(SpokenPhase.LISTENING, message.now.phase)
        dictation.hears(Heard.Words("gol gol"))
        advanceTimeBy(1_001)
        assertEquals("words do not start the minute anew", SpokenPhase.WRITING, message.now.phase)
        assertEquals(1, dictation.finishes)
    }

    @Test
    fun silenceIsToldAndAskedAgain() = runTest {
        val message = listening()
        dictation.hears(Heard.Failed(DictationProblem.NOTHING_HEARD, code = 6))
        runCurrent()
        assertEquals("with the service's own number", Spoken(SpokenPhase.FAILED, "", DictationProblem.NOTHING_HEARD, 6), message.now)
        assertEquals(listOf(true, false), quiet)

        message.start("")
        runCurrent()
        assertEquals(2, dictation.starts)
        assertEquals(Spoken(SpokenPhase.OPENING), message.now)
        dictation.hears(Heard.Done("  "))
        runCurrent()
        assertEquals("an empty answer is silence too", DictationProblem.NOTHING_HEARD, message.now.problem)
    }

    @Test
    fun wordsHeardBeforeAFailureAreNotLost() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("az kaldı"), Heard.Failed(DictationProblem.OFFLINE))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.HEARD, "Az kaldı"), message.now)

        message.start("")
        runCurrent()
        dictation.hears(Heard.Words("bir dakika"), Heard.Done(""))
        runCurrent()
        assertEquals("nor before an answer without words", Spoken(SpokenPhase.HEARD, "Bir dakika"), message.now)
    }

    @Test
    fun aServiceThatGaveUpIsFollowedByAnotherAndTheViewerSeesIt() = runTest {
        val message = message()
        message.start("Merhaba")
        runCurrent()
        dictation.hears(Heard.Opening(), Heard.Listening)
        runCurrent()
        assertEquals(SpokenPhase.LISTENING, message.now.phase)

        dictation.hears(Heard.Opening())
        runCurrent()
        assertEquals("nobody listens until the next one has opened", Spoken(SpokenPhase.OPENING, "Merhaba"), message.now)
        dictation.hears(Heard.Listening, Heard.Words("canım"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.LISTENING, "Merhaba canım"), message.now)

        message.start("")
        runCurrent()
        dictation.hears(Heard.Listening, Heard.Opening())
        advanceTimeBy(60_000)
        assertEquals("nor for ever", Spoken(SpokenPhase.FAILED, "", DictationProblem.NOT_WORKING), message.now)
    }

    @Test
    fun theNumberOfARefusalIsNotLostWhenTheNextServiceNeverOpens() = runTest {
        val message = message()
        message.start("")
        runCurrent()
        dictation.hears(Heard.Opening(), Heard.Opening(code = 8), Heard.Opening())
        advanceTimeBy(16_001)
        assertEquals(Spoken(SpokenPhase.FAILED, "", DictationProblem.NOT_WORKING, 8), message.now)

        message.start("")
        advanceTimeBy(16_001)
        assertEquals("nor kept for the next message", Spoken(SpokenPhase.FAILED, "", DictationProblem.NOT_WORKING), message.now)
    }

    @Test
    fun aServiceThatBreaksOffIsNotWaitedFor() = runTest {
        val message = listening()
        dictation.breaksOff()
        runCurrent()
        assertEquals(DictationProblem.NOT_WORKING, message.now.problem)
        assertEquals(listOf(true, false), quiet)
    }

    @Test
    fun goingElsewhereEndsTheListeningAtOnce() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("yarım"))
        runCurrent()
        message.stop()
        runCurrent()
        assertEquals(Spoken(), message.now)
        assertFalse(dictation.listening)
        assertEquals(listOf(true, false), quiet)
        advanceTimeBy(120_000)
        assertEquals("and nothing comes of it later", Spoken(), message.now)
        assertEquals(0, dictation.finishes)
    }

    @Test
    fun startingAnewForgetsTheFirstTry() = runTest {
        val message = listening()
        dictation.hears(Heard.Words("yanlış"))
        runCurrent()
        message.start("")
        runCurrent()
        assertEquals(Spoken(SpokenPhase.OPENING), message.now)
        assertTrue(dictation.listening)
        dictation.hears(Heard.Done("doğru"))
        runCurrent()
        assertEquals("Doğru", message.now.text)

        message.start("")
        runCurrent()
        dictation.hears(Heard.Failed(DictationProblem.NOTHING_HEARD))
        runCurrent()
        assertEquals("silence brings back nothing said before", SpokenPhase.FAILED, message.now.phase)
    }

    @Test
    fun theMicrophoneIsAskedForWithTheSoundOn() = runTest {
        val message = message()
        message.ask("Yarım")
        assertEquals(Spoken(SpokenPhase.ASKING, "Yarım"), message.now)
        message.refuse()
        assertEquals(Spoken(SpokenPhase.FAILED, "Yarım", DictationProblem.NOT_ALLOWED), message.now)
        assertEquals(emptyList<Boolean>(), quiet)
        assertEquals(0, dictation.starts)
    }
}
