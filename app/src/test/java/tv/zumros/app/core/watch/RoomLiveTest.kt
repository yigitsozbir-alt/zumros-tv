package tv.zumros.app.core.watch

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.asObject

class RoomLiveTest {

    private val connector = FakeRoomConnector()
    private var ids = 0

    private fun TestScope.live() =
        RoomLive("room-1", connector, backgroundScope, clock = { currentTime }, newId = { "id-${++ids}" })

    private fun TestScope.opened(room: Room = room()): RoomLive = live().also {
        it.start()
        connector.line.hello(room, serverTime = currentTime)
        runCurrent()
    }

    private fun sent(index: Int = 0): Map<String, Any?> = Json.parse(connector.line.sent[index]).asObject().orEmpty()

    @Test
    fun theGreetingBringsTheRoomAndWhatWasSaid() = runTest {
        val live = live()
        live.start()
        assertEquals(LiveStatus.CONNECTING, live.state.value.status)
        connector.line.hello(room(online = setOf("me")), messages = listOf(FakeRoomConnector.message("1", "owner", "Hoş geldin", 5)))
        runCurrent()
        val state = live.state.value
        assertEquals(LiveStatus.OPEN, state.status)
        assertEquals("me", state.you)
        assertEquals(listOf("Hoş geldin"), state.lines.map { it.text })
        assertEquals(listOf(false, true), state.room?.members?.map { it.online })
    }

    @Test
    fun aMessageIsShownAtOnceAndSettlesWhenTheRoomEchoesIt() = runTest {
        val live = opened()
        live.say("Başlıyor!")
        assertEquals(LineState.SENDING, live.state.value.lines.single().state)
        assertEquals(mapOf("type" to "chat", "text" to "Başlıyor!", "clientMsgId" to "id-1"), sent())
        connector.line.chat("7", "me", "Başlıyor!", at = 9, clientMsgId = "id-1")
        runCurrent()
        val line = live.state.value.lines.single()
        assertEquals("7" to LineState.SENT, line.id to line.state)
        advanceTimeBy(20_000)
        assertEquals(LineState.SENT, live.state.value.lines.single().state)
    }

    @Test
    fun aMessageNobodyEchoesHasFailedAndARefusedOneSaysWhy() = runTest {
        val live = opened()
        live.say("bir")
        live.say("iki")
        live.say("üç")
        connector.line.says(mapOf("type" to "error", "code" to "validation_failed", "clientMsgId" to "id-2"))
        connector.line.says(mapOf("type" to "error", "code" to "rate_limited", "clientMsgId" to "id-3"))
        advanceTimeBy(10_001)
        assertEquals(listOf(LineState.FAILED, LineState.REFUSED, LineState.TOO_FAST), live.state.value.lines.map { it.state })
    }

    @Test
    fun aLostConnectionComesBackByItselfAndSendsWhatWaited() = runTest {
        val live = opened()
        connector.line.ends(RoomConnector.LOST)
        runCurrent()
        assertEquals(LiveStatus.LOST, live.state.value.status)
        live.say("Geliyorum")
        advanceTimeBy(999)
        assertEquals(1, connector.lines.size)
        advanceTimeBy(2)
        assertEquals(2, connector.lines.size)
        assertTrue(connector.line.sent.isEmpty())
        connector.line.hello(room(rev = 3), serverTime = currentTime)
        runCurrent()
        assertEquals("Geliyorum", sent()["text"])
        assertEquals(3L, live.state.value.room?.rev)
        assertEquals(listOf(LineState.SENDING), live.state.value.lines.map { it.state })
    }

    @Test
    fun aMessageTheRoomAlreadyHasIsNotSentTwice() = runTest {
        val live = opened()
        live.say("Tamam")
        connector.line.ends(RoomConnector.LOST)
        advanceTimeBy(1_001)
        connector.line.hello(room(), messages = listOf(FakeRoomConnector.message("4", "me", "Tamam", 1, clientMsgId = "id-1")))
        runCurrent()
        assertTrue(connector.line.sent.isEmpty())
        assertEquals(LineState.SENT, live.state.value.lines.single().state)
    }

    @Test
    fun attemptsGrowFurtherApartAndTheNetworksReturnEndsTheWait() = runTest {
        val live = live()
        live.start()
        for ((attempts, wait) in listOf(1 to 1_000L, 2 to 2_000L, 3 to 4_000L, 4 to 8_000L, 5 to 15_000L, 6 to 15_000L)) {
            assertEquals(attempts, connector.lines.size)
            connector.line.ends(RoomConnector.LOST)
            advanceTimeBy(wait - 1)
            assertEquals(attempts, connector.lines.size)
            advanceTimeBy(2)
        }
        connector.line.ends(RoomConnector.LOST)
        runCurrent()
        live.wake()
        assertEquals(8, connector.lines.size)
        live.wake()
        assertEquals("one attempt at a time", 8, connector.lines.size)
    }

    @Test
    fun aConnectionThatStopsAnsweringIsGivenUp() = runTest {
        val live = opened()
        advanceTimeBy(25_001)
        assertEquals("ping", connector.line.sent.last())
        connector.line.saysPong()
        advanceTimeBy(25_000)
        assertEquals(2, connector.line.sent.count { it == "ping" })
        val silent = connector.line
        advanceTimeBy(8_001)
        assertEquals(LiveStatus.LOST, live.state.value.status)
        assertTrue(silent.closed)
        assertEquals(2, connector.lines.size)
        // What the given-up connection still says is not heard.
        silent.chat("9", "owner", "geç", 1)
        runCurrent()
        assertTrue(live.state.value.lines.isEmpty())
    }

    @Test
    fun aConnectionThatNeverGreetsIsGivenUpAndTriedAgain() = runTest {
        val live = live()
        live.start()
        val silent = connector.line
        advanceTimeBy(14_999)
        assertFalse(silent.closed)
        advanceTimeBy(2)
        assertTrue(silent.closed)
        advanceTimeBy(1_000)
        assertEquals(2, connector.lines.size)
        connector.line.hello(room(), serverTime = currentTime)
        advanceTimeBy(20_000)
        assertEquals("the greeting ends the wait", LiveStatus.OPEN, live.state.value.status)
        assertEquals(2, connector.lines.size)
    }

    @Test
    fun theRoomsLastWordEndsItForGood() = runTest {
        val endings = mapOf(
            RoomConnector.SESSION to RoomEnding.SESSION,
            RoomConnector.NOT_A_MEMBER to RoomEnding.REMOVED,
            RoomConnector.REPLACED to RoomEnding.REPLACED,
            RoomConnector.ROOM_CLOSED to RoomEnding.CLOSED,
        )
        for ((code, ending) in endings) {
            val live = opened()
            val before = connector.lines.size
            connector.line.ends(code)
            advanceTimeBy(60_000)
            assertEquals(LiveStatus.ENDED to ending, live.state.value.status to live.state.value.ending)
            assertEquals(before, connector.lines.size)
            live.wake()
            live.start()
            assertEquals(before, connector.lines.size)
        }
        val old = opened(room(expiresAt = currentTime + 10))
        advanceTimeBy(11)
        connector.line.ends(RoomConnector.ROOM_CLOSED)
        runCurrent()
        assertEquals(RoomEnding.EXPIRED, old.state.value.ending)
    }

    @Test
    fun aReactionPassesAndTooManyAreHeldBackForAMoment() = runTest {
        val live = opened()
        live.react("👏")
        assertEquals(mapOf("type" to "reaction", "emoji" to "👏"), sent())
        connector.line.says(mapOf("type" to "reaction", "userId" to "owner", "emoji" to "🔥", "at" to 1))
        connector.line.says(mapOf("type" to "reaction", "userId" to "owner", "emoji" to "<b>", "at" to 1))
        connector.line.says(mapOf("type" to "error", "code" to "rate_limited"))
        runCurrent()
        assertEquals(listOf("🔥"), live.state.value.reactions.map { it.emoji })
        assertTrue(live.state.value.slow)
        live.react("👏")
        assertEquals(1, connector.line.sent.size)
        advanceTimeBy(3_001)
        assertTrue(live.state.value.reactions.isEmpty())
        assertFalse(live.state.value.slow)
    }

    @Test
    fun aChannelIsChosenWithTheRevisionItReplacesAndOldNewsIsIgnored() = runTest {
        val live = opened(room(RoomChannel("Örnek Haber"), rev = 4))
        assertTrue(live.choose(RoomChannel("Örnek Spor", "ornek.spor"), ifRev = 4))
        assertEquals("""{"type":"channel","name":"Örnek Spor","tvgId":"ornek.spor","ifRev":4}""", connector.line.sent.single())
        connector.line.says(mapOf("type" to "channel", "channel" to mapOf("name" to "Örnek Spor"), "rev" to 5, "userId" to "me", "at" to 1))
        connector.line.says(mapOf("type" to "channel", "channel" to mapOf("name" to "Eski"), "rev" to 3, "userId" to "owner", "at" to 1))
        runCurrent()
        val room = live.state.value.room
        assertEquals(Triple("Örnek Spor", 5L, "me"), Triple(room?.channel?.name, room?.rev, room?.channelBy))
        connector.line.ends(RoomConnector.LOST)
        runCurrent()
        assertFalse("a room that is away cannot be told", live.choose(RoomChannel("Örnek Haber"), ifRev = 5))
    }

    @Test
    fun stoppedItIsSilentAndStartsAgainWithWhatItKnew() = runTest {
        val live = opened()
        connector.line.chat("1", "owner", "Selam", 1)
        runCurrent()
        live.stop()
        assertTrue(connector.line.closed)
        advanceTimeBy(120_000)
        assertEquals(1, connector.lines.size)
        assertEquals("Selam", live.state.value.lines.single().text)
        live.start()
        assertEquals(2, connector.lines.size)
        assertEquals(LiveStatus.LOST, live.state.value.status)
    }

    @Test
    fun wordsThatAreNoneOfTheRoomsAreIgnored() = runTest {
        val live = opened()
        val before = live.state.value
        for (text in listOf("", "{", "[]", "{\"type\":\"new\"}", "{\"type\":\"chat\",\"id\":\"1\"}", "{\"type\":\"room\"}")) {
            assertNull(text, WatchJson.event(text))
        }
        connector.line.says(mapOf("type" to "surprise"))
        runCurrent()
        assertEquals(before, live.state.value)
    }
}
