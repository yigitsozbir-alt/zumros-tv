package tv.zumros.app.core.watch

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomFollowerTest {

    private val news = RoomChannel("Örnek Haber")
    private val sport = RoomChannel("Örnek Spor", "ornek.spor")
    private val film = RoomChannel("Örnek Sinema")
    private val elsewhere = RoomChannel("Yalnız Orada")

    private val tuner = object : RoomTuner {
        val list = mutableListOf(news, sport, film)
        val tuned = mutableListOf<RoomChannel>()
        override var playing: RoomChannel? = news
        override fun has(channel: RoomChannel) = channel in list
        override fun isPlaying(channel: RoomChannel) = channel == playing
        override fun tune(channel: RoomChannel): Boolean {
            if (channel !in list) return false
            tuned += channel
            playing = channel
            return true
        }
    }
    private val asked = mutableListOf<Pair<RoomChannel, Long>>()
    private val moves = mutableListOf<RoomMove>()
    private var connected = true

    private fun TestScope.follower() = RoomFollower(
        scope = this,
        tuner = tuner,
        choose = { channel, rev -> connected.also { if (it) asked += channel to rev } },
        onMove = { moves += it },
    )

    private fun RoomFollower.viewerPlays(channel: RoomChannel) {
        tuner.playing = channel
        onPlaying(channel, byViewer = true)
    }

    @Test
    fun joiningGoesToTheRoomsChannel() = runTest {
        val follower = follower()
        follower.enter(room(sport, rev = 4), "me")
        assertEquals(listOf(sport), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertTrue("going there changes nothing for the others", asked.isEmpty())
    }

    @Test
    fun aRoomWithoutAChannelGetsTheOnePlayingHere() = runTest {
        val follower = follower()
        follower.enter(room(rev = 0), "me")
        assertEquals(listOf(news to 0L), asked)
        follower.onRoom(room(news, rev = 1, by = "me"))
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertTrue(moves.isEmpty())
    }

    @Test
    fun aMemberWhoMayNotChooseGivesTheRoomNothing() = runTest {
        val follower = follower()
        follower.enter(room(rev = 0, everyoneChooses = false), "me")
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun theViewersNewChannelBecomesTheRoomsAfterThreeSeconds() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        assertEquals(RoomPlace.MOVING, follower.place.value)
        advanceTimeBy(2_999)
        assertTrue(asked.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(sport to 1L), asked)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertTrue(moves.isEmpty())
    }

    @Test
    fun onlyTheLastOfSeveralChangesReachesTheRoom() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(2_000)
        follower.viewerPlays(film)
        advanceTimeBy(2_000)
        assertTrue(asked.isEmpty())
        advanceTimeBy(1_001)
        assertEquals(listOf(film to 1L), asked)
    }

    @Test
    fun backKeepsTheChannelToThisDevice() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        assertFalse("nothing to stop yet", follower.back())
        follower.viewerPlays(sport)
        assertTrue(follower.back())
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(RoomMove.WatchingApart(news)), moves)
        assertFalse(follower.back())
    }

    @Test
    fun whoMayNotChooseWatchesApart() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1, everyoneChooses = false), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
    }

    @Test
    fun losingTheRightToChooseStopsTheCount() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        follower.onRoom(room(news, rev = 1, everyoneChooses = false))
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
    }

    @Test
    fun theRoomsNewChannelPlaysHereAndSaysWhoChangedIt() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals(listOf(film), tuner.tuned)
        assertEquals(listOf(RoomMove.ChangedBy("owner", film)), moves)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun aDeviceThatWatchesApartIsNotPulledBackAndReturnsWhenTheViewerSaysSo() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        follower.back()
        follower.onRoom(room(film, rev = 2, by = "owner"))
        follower.viewerPlays(news)
        advanceTimeBy(60_000)
        assertTrue(tuner.tuned.isEmpty())
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)

        follower.returnToRoom()
        assertEquals(listOf(film), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun watchingTheRoomsChannelAgainIsBeingTogether() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        follower.back()
        follower.viewerPlays(news)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        follower.viewerPlays(sport)
        follower.back()
        follower.onRoom(room(sport, rev = 2, by = "owner"))
        assertEquals("the room came to the channel this device plays", RoomPlace.TOGETHER, follower.place.value)
        assertTrue(tuner.tuned.isEmpty())
    }

    @Test
    fun aChannelThatIsNotInTheListLeavesThePictureAlone() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.onRoom(room(elsewhere, rev = 2, by = "owner"))
        assertEquals(RoomPlace.MISSING, follower.place.value)
        assertEquals(news, tuner.playing)
        assertEquals(listOf(RoomMove.NotHere(elsewhere)), moves)

        // Zapping on meanwhile is this viewer's own matter; the next channel the room has is followed.
        follower.viewerPlays(sport)
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        follower.onRoom(room(film, rev = 3, by = "owner"))
        assertEquals(film, tuner.playing)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun aListThatGainsTheChannelOffersTheWayBackAndDoesNotTakeIt() = runTest {
        val follower = follower()
        follower.enter(room(elsewhere, rev = 1), "me")
        assertEquals(RoomPlace.MISSING, follower.place.value)
        follower.onListChanged()
        assertEquals(RoomPlace.MISSING, follower.place.value)
        tuner.list += elsewhere
        follower.onListChanged()
        assertEquals(RoomPlace.APART, follower.place.value)
        assertTrue(tuner.tuned.isEmpty())
    }

    @Test
    fun someoneFasterWinsAndThisDeviceStaysWhereItIs() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        follower.onRoom(room(film, rev = 2, by = "owner"))
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        assertEquals(sport, tuner.playing)
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(RoomMove.Overtaken(film)), moves)
    }

    @Test
    fun aRefusedChangeLeavesThisDeviceApart() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        // The server's answer to a stale change: the room as it is.
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals(sport, tuner.playing)
        assertEquals(RoomPlace.APART, follower.place.value)
    }

    @Test
    fun aChangeNobodyConfirmsWasNotMade() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        advanceTimeBy(6_001)
        assertEquals(RoomPlace.APART, follower.place.value)

        connected = false
        follower.returnToRoom()
        follower.viewerPlays(film)
        advanceTimeBy(3_001)
        assertEquals(RoomPlace.APART, follower.place.value)
    }

    @Test
    fun aConfirmationDoesNotStopTheNextChange() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        follower.viewerPlays(film)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        assertEquals(RoomPlace.MOVING, follower.place.value)
        advanceTimeBy(3_001)
        assertEquals(listOf(sport to 1L, film to 2L), asked)
        follower.onRoom(room(film, rev = 3, by = "me"))
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertTrue(moves.isEmpty())
    }

    @Test
    fun afterARestartNothingChangesByItself() = runTest {
        val follower = follower()
        tuner.playing = null
        follower.resume(room(film, rev = 5), "me")
        assertEquals(RoomPlace.APART, follower.place.value)
        tuner.playing = news
        follower.onPlaying(news, byViewer = false)
        follower.onRoom(room(sport, rev = 6, by = "owner"))
        advanceTimeBy(60_000)
        assertTrue(tuner.tuned.isEmpty())
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
        // The channel that resumes may be the room's.
        tuner.playing = sport
        follower.onPlaying(sport, byViewer = false)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun nothingHappensOutsideARoom() = runTest {
        val follower = follower()
        follower.viewerPlays(sport)
        follower.onRoom(room(film, rev = 9))
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        follower.leave()
        runCurrent()
        advanceTimeBy(60_000)
        follower.onRoom(room(film, rev = 10, by = "owner"))
        assertTrue(asked.isEmpty())
        assertEquals(listOf(news), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }
}
