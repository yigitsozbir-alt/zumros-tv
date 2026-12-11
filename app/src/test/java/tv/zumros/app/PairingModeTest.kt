package tv.zumros.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingModeTest {

    private val neverRead: () -> Boolean = { throw AssertionError("the way the app was started must not be read") }

    @Test
    fun aBuildMadeToPairPairsWhateverItIsStartedWith() {
        assertTrue(signsInByPairing(builtToPair = true, debuggable = false, requested = neverRead))
        assertTrue(signsInByPairing(builtToPair = true, debuggable = true, requested = neverRead))
    }

    @Test
    fun aDebugBuildPairsOnlyWhenItIsStartedSo() {
        assertTrue(signsInByPairing(builtToPair = false, debuggable = true, requested = { true }))
        assertFalse(signsInByPairing(builtToPair = false, debuggable = true, requested = { false }))
    }

    @Test
    fun aBuildThatIsNotDebuggableNeverReadsHowItWasStarted() {
        assertFalse(signsInByPairing(builtToPair = false, debuggable = false, requested = neverRead))
    }
}
