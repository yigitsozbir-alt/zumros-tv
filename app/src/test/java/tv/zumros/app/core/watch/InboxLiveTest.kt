package tv.zumros.app.core.watch

import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxLiveTest {

    private val connector = FakeInboxConnector()
    private var news = 0

    private fun TestScope.started() = InboxLive(connector, backgroundScope) { news++ }.also { it.start() }

    private fun TestScope.opened() = started().also {
        connector.line.greets()
        runCurrent()
    }

    @Test
    fun everyWordFromTheServerIsNewsAndTheGreetingToo() = runTest {
        started()
        assertEquals("nothing is known to be new yet", 0, news)
        connector.line.greets()
        runCurrent()
        assertEquals("something may have come before the connection stood", 1, news)
        connector.line.hasNews()
        connector.line.hasNews()
        runCurrent()
        assertEquals(3, news)
        connector.line.says(mapOf("type" to "somethingElse"))
        connector.line.says(emptyMap())
        connector.line.saysPong()
        runCurrent()
        assertEquals(3, news)
    }

    @Test
    fun itSaysNothingButAPingEveryFortyFiveSeconds() = runTest {
        opened()
        repeat(4) {
            advanceTimeBy(45_001)
            connector.line.saysPong()
            runCurrent()
        }
        assertEquals(List(4) { "ping" }, connector.line.sent)
        assertEquals(1, connector.lines.size)
        assertEquals("a quiet connection asks for nothing", 1, news)
    }

    @Test
    fun aConnectionTheNetworkDroppedSilentlyIsReplacedAndWhatWasMissedIsAskedFor() = runTest {
        opened()
        advanceTimeBy(45_001)
        assertEquals(listOf("ping"), connector.line.sent)
        advanceTimeBy(8_000)
        assertTrue("no answer to the ping", connector.line.closed)
        advanceTimeBy(1_990)
        assertEquals(1, connector.lines.size)
        advanceTimeBy(20)
        assertEquals(2, connector.lines.size)
        connector.line.greets()
        runCurrent()
        assertEquals(2, news)
    }

    @Test
    fun attemptsGrowFurtherApartUntilAConnectionHasHeld() = runTest {
        started()
        val waits = listOf(2_000L, 5_000L, 15_000L, 60_000L, 300_000L, 300_000L)
        suspend fun TestScope.fails(wait: Long) {
            val before = connector.lines.size
            connector.line.ends(RoomConnector.LOST)
            advanceTimeBy(wait - 1)
            assertEquals("not before $wait ms", before, connector.lines.size)
            advanceTimeBy(2)
            assertEquals("after $wait ms", before + 1, connector.lines.size)
        }
        for (wait in waits.dropLast(1)) fails(wait)
        // One that greets and falls at once is no better than one that never opened.
        connector.line.greets()
        runCurrent()
        fails(waits.last())
        connector.line.greets()
        advanceTimeBy(45_001)
        connector.line.saysPong()
        runCurrent()
        fails(waits.first())
    }

    @Test
    fun theNextStartBeginsWithTheShortWaits() = runTest {
        val inbox = started()
        repeat(4) {
            connector.line.ends(RoomConnector.LOST)
            advanceTimeBy(60_001)
        }
        inbox.stop()
        inbox.start()
        val opened = connector.lines.size
        connector.line.ends(RoomConnector.LOST)
        advanceTimeBy(2_001)
        assertEquals(opened + 1, connector.lines.size)
    }

    @Test
    fun aConnectionThatOpensAndSaysNothingIsGivenUp() = runTest {
        started()
        advanceTimeBy(15_001)
        assertTrue(connector.line.closed)
        advanceTimeBy(2_000)
        assertEquals(2, connector.lines.size)
        assertEquals(0, news)
    }

    @Test
    fun theNetworksReturnEndsTheWaitAndChecksAnOpenConnection() = runTest {
        val inbox = opened()
        inbox.wake()
        assertEquals(listOf("ping"), connector.line.sent)
        inbox.wake()
        assertEquals("one ping at a time", 1, connector.line.sent.size)
        connector.line.ends(RoomConnector.LOST)
        runCurrent()
        inbox.wake()
        assertEquals(2, connector.lines.size)
        inbox.wake()
        assertEquals("one attempt at a time", 2, connector.lines.size)
    }

    @Test
    fun aServerWithoutItOrAnotherDeviceInItsPlaceIsNotAskedAgainUntilTheNextStart() = runTest {
        for (code in listOf(RoomConnector.NOT_A_MEMBER, RoomConnector.REPLACED)) {
            val inbox = started()
            val opened = connector.lines.size
            connector.line.ends(code)
            advanceTimeBy(3_600_000)
            inbox.wake()
            assertEquals("$code", opened, connector.lines.size)
            inbox.stop()
            inbox.start()
            assertEquals("$code", opened + 1, connector.lines.size)
            inbox.stop()
        }
        assertEquals(0, news)
    }

    @Test
    fun theEndOfTheSessionIsNewsForTheAppToFindOut() = runTest {
        opened()
        connector.line.ends(RoomConnector.SESSION)
        runCurrent()
        assertEquals(2, news)
        advanceTimeBy(299_000)
        assertEquals("a signed-out device does not keep knocking", 1, connector.lines.size)
    }

    @Test
    fun aServerThatAsksForFewerAttemptsGetsThem() = runTest {
        started()
        connector.line.ends(RoomConnector.TOO_MANY)
        advanceTimeBy(299_000)
        assertEquals(1, connector.lines.size)
        advanceTimeBy(2_000)
        assertEquals(2, connector.lines.size)
    }

    @Test
    fun offScreenThereIsNoConnectionAndNoLateWordIsHeard() = runTest {
        val inbox = opened()
        val first = connector.line
        inbox.stop()
        assertTrue(first.closed)
        first.hasNews()
        first.ends(RoomConnector.LOST)
        advanceTimeBy(3_600_000)
        assertEquals(1, news)
        assertEquals(1, connector.lines.size)
        inbox.start()
        inbox.start()
        assertEquals("one connection, however often it is started", 2, connector.lines.size)
        assertFalse(connector.line.closed)
    }

    @Test
    fun aRefusalBeforeAnythingIsOpenLeavesNothingBehind() = runTest {
        val refusing = object : InboxConnector {
            var asked = 0
            override fun openInbox(listener: RoomConnector.Listener): RoomConnector.Connection {
                asked++
                listener.onEnded(RoomConnector.NOT_A_MEMBER)
                return FakeRoomConnector().open("", listener)
            }
        }
        // As the app's main thread does it: the refusal is heard before there is a connection to give up.
        val inbox = InboxLive(refusing, backgroundScope + UnconfinedTestDispatcher(testScheduler)) { news++ }
        inbox.start()
        advanceTimeBy(3_600_000)
        assertEquals(1, refusing.asked)
        inbox.start()
        assertEquals("the next start tries again", 2, refusing.asked)
    }
}
