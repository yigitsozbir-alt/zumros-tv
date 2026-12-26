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
        override var listed = true
        override var playing: RoomChannel? = news
        override fun has(channel: RoomChannel) = channel in list
        override fun isPlaying(channel: RoomChannel) = channel == playing
        override fun tune(channel: RoomChannel): Boolean {
            if (channel !in list) return false
            tuned += channel
            playing = channel
            told(false)
            return true
        }

        /** The player says whatever it tunes, the room's channel too. */
        var told: (byViewer: Boolean) -> Unit = {}
    }
    private val asked = mutableListOf<Pair<RoomChannel, Long>>()
    private val moves = mutableListOf<RoomMove>()
    private var connected = true

    private fun TestScope.follower() = RoomFollower(
        scope = this,
        tuner = tuner,
        choose = { channel, rev -> connected.also { if (it) asked += channel to rev } },
        onMove = { moves += it },
    ).also { tuner.told = it::onTuned }

    /** The viewer goes to [channel], which shows no picture yet. */
    private fun RoomFollower.viewerTunes(channel: RoomChannel) {
        onLeaving()
        tuner.playing = channel
        onTuned(byViewer = true)
    }

    private fun RoomFollower.viewerPlays(channel: RoomChannel) {
        viewerTunes(channel)
        onPlaying(channel, byViewer = true)
    }

    /** The app goes to another channel by itself, or to none. */
    private fun RoomFollower.appTunes(channel: RoomChannel?) {
        tuner.playing = channel
        onTuned(byViewer = false)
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
    fun aChannelTheViewerHasAlreadyLeftIsNotSent() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(1_500)
        // On to the next one, which takes its time to show a picture.
        follower.viewerTunes(film)
        advanceTimeBy(10_000)
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.OPENING, follower.place.value)
        follower.onPlaying(film, byViewer = true)
        advanceTimeBy(3_001)
        assertEquals(listOf(film to 1L), asked)
        assertTrue(moves.isEmpty())
    }

    @Test
    fun aChannelTheViewerIsJustLeavingIsNotSentEither() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(2_900)
        // The press; the next channel is tuned a moment later, once the presses have settled.
        follower.onLeaving()
        assertEquals("the room is not going there any more", RoomPlace.OPENING, follower.place.value)
        advanceTimeBy(350)
        assertTrue(asked.isEmpty())
        follower.viewerPlays(film)
        advanceTimeBy(3_001)
        assertEquals(listOf(film to 1L), asked)
    }

    @Test
    fun aNewChannelThatNeverStartsIsNotTakenForTheRooms() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerTunes(sport)
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.OPENING, follower.place.value)
        follower.onGaveUp()
        assertEquals("now the way back is offered", RoomPlace.ADRIFT, follower.place.value)
        // One that starts and dies at once is not given to the others.
        follower.viewerPlays(film)
        follower.onGaveUp()
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertTrue(asked.isEmpty())
        assertTrue(moves.isEmpty())
    }

    @Test
    fun backKeepsAChannelHereBeforeItsPictureToo() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerTunes(sport)
        assertTrue(follower.back())
        follower.onPlaying(sport, byViewer = true)
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(RoomMove.WatchingApart(news)), moves)
    }

    @Test
    fun aLateYesToAnEarlierChannelTakesNobodyBackToIt() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals(listOf(sport to 1L), asked)
        follower.viewerPlays(film)
        advanceTimeBy(1_000)
        // On from there too, before the room has answered the first.
        follower.viewerTunes(news)
        advanceTimeBy(2_001)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        assertTrue(tuner.tuned.isEmpty())
        assertTrue(moves.isEmpty())
    }

    @Test
    fun whoGoesBackBeforeTheRoomHasAnsweredIsLeftThereAndTheRoomComes() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        // The room's own channel again, and its picture before the room's yes to the other one.
        follower.viewerPlays(news)
        assertEquals("the room is about to be elsewhere", RoomPlace.MOVING, follower.place.value)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        assertEquals(RoomPlace.MOVING, follower.place.value)
        advanceTimeBy(3_001)
        assertEquals(listOf(sport to 1L, news to 2L), asked)
        follower.onRoom(room(news, rev = 3, by = "me"))
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertTrue(tuner.tuned.isEmpty())
        assertTrue(moves.isEmpty())
    }

    @Test
    fun aSecondChangeIsSentOnceTheFirstIsAnswered() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        follower.viewerPlays(film)
        advanceTimeBy(3_001)
        assertEquals("it would be out of date", listOf(sport to 1L), asked)
        assertEquals(RoomPlace.MOVING, follower.place.value)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        runCurrent()
        assertEquals(listOf(sport to 1L, film to 2L), asked)

        // No answer at all is an answer too, after a while.
        follower.viewerPlays(news)
        advanceTimeBy(6_001)
        assertEquals(news to 2L, asked.last())
        assertTrue(moves.isEmpty())
    }

    @Test
    fun aYesThatComesFarTooLateTakesNobodyBack() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001 + 6_001)
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        follower.viewerTunes(film)
        follower.onRoom(room(sport, rev = 2, by = "me"))
        assertTrue(tuner.tuned.isEmpty())
        assertEquals(RoomPlace.OPENING, follower.place.value)
        follower.onPlaying(film, byViewer = true)
        advanceTimeBy(3_001)
        assertEquals(film to 2L, asked.last())
        assertEquals(listOf(RoomMove.NotTaken(news)), moves)
        // From another device of the same account it is a change like anybody's.
        follower.onRoom(room(film, rev = 3, by = "me"))
        follower.onRoom(room(news, rev = 4, by = "me"))
        assertEquals(listOf(news), tuner.tuned)
    }

    @Test
    fun aChangeTheRoomNeverAnswersLeavesNothingBehind() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        follower.viewerPlays(film)
        advanceTimeBy(1_000)
        follower.viewerTunes(elsewhere)
        advanceTimeBy(10_000)
        follower.onGaveUp()
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals("somebody else's change is followed", listOf(film), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun backOnASecondChangeHoldsWhateverTheRoomSaysToTheFirst() = runTest {
        val follower = follower()
        follower.enter(room(rev = 0), "me")
        follower.onRoom(room(news, rev = 1, by = "me"))
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        follower.viewerPlays(film)
        assertTrue(follower.back())
        follower.onRoom(room(sport, rev = 2, by = "me"))
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(news to 0L, sport to 1L), asked)
        assertTrue(tuner.tuned.isEmpty())
        assertEquals(listOf(RoomMove.WatchingApart(sport)), moves)
    }

    @Test
    fun whoIsJustChangingChannelIsNotPulledAwayByAnothersChange() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.viewerTunes(sport)
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertTrue(tuner.tuned.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(RoomMove.Overtaken(film)), moves)
        follower.onPlaying(sport, byViewer = true)
        advanceTimeBy(60_000)
        assertTrue(asked.isEmpty())
        // Who watches apart is told that once, whatever becomes of an earlier change.
        moves.clear()
        follower.returnToRoom()
        follower.viewerPlays(news)
        advanceTimeBy(3_001)
        follower.viewerTunes(sport)
        follower.back()
        follower.onRoom(room(news, rev = 3, by = "owner"))
        assertEquals(RoomPlace.APART, follower.place.value)
        assertEquals(listOf(RoomMove.WatchingApart(news)), moves)
    }

    @Test
    fun aRoomThatNeverTookAChannelIsNothingToBeApartFrom() = runTest {
        val follower = follower()
        tuner.playing = null
        follower.enter(room(rev = 0), "me")
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals(listOf(sport to 0L), asked)
        follower.viewerTunes(film)
        assertTrue(follower.back())
        assertEquals(RoomPlace.APART, follower.place.value)
        advanceTimeBy(6_001)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        follower.onRoom(room(news, rev = 1, by = "owner"))
        assertEquals("its first channel is everybody's", listOf(news), tuner.tuned)
    }

    @Test
    fun aRoomWithoutAChannelGetsTheFirstOneThatPlaysHere() = runTest {
        val follower = follower()
        tuner.playing = null
        follower.enter(room(rev = 0), "me")
        assertTrue(asked.isEmpty())
        follower.appTunes(news)
        follower.onPlaying(news, byViewer = false)
        assertEquals(listOf(news to 0L), asked)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)

        // Another device was faster. Nobody chose anything here, so nobody is kept from it.
        follower.onRoom(room(film, rev = 1, by = "owner"))
        assertEquals(listOf(film), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertEquals(listOf(RoomMove.ChangedBy("owner", film)), moves)

        asked.clear()
        follower.enter(room(rev = 0, everyoneChooses = false), "me")
        follower.onPlaying(film, byViewer = false)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aRoomWithoutAChannelTakesTheNextOneWhateverBecameOfTheFirst() = runTest {
        val follower = follower()
        follower.enter(room(rev = 0), "me")
        advanceTimeBy(6_001)
        assertEquals("the first was refused, or the connection went", listOf(news to 0L), asked)
        follower.viewerPlays(sport)
        assertTrue(follower.back())
        assertEquals("nothing to be apart from", RoomPlace.TOGETHER, follower.place.value)
        follower.viewerPlays(film)
        advanceTimeBy(3_001)
        assertEquals(listOf(news to 0L, film to 0L), asked)
        assertTrue(moves.isEmpty())
    }

    @Test
    fun whoMayNotChooseStillFollowsTheRoomsFirstChannel() = runTest {
        val follower = follower()
        follower.enter(room(rev = 0, everyoneChooses = false), "me")
        follower.viewerPlays(sport)
        follower.onRoom(room(film, rev = 1, by = "owner", everyoneChooses = false))
        assertEquals(listOf(film), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        assertEquals(listOf(RoomMove.ChangedBy("owner", film)), moves)
    }

    @Test
    fun aRoomOpenedFromItsCardGetsTheChannelPlayingHereOnlyWhenItHasNone() = runTest {
        val follower = follower()
        follower.resume(room(rev = 0, everyoneChooses = false), "me")
        assertTrue(asked.isEmpty())
        follower.resume(room(rev = 0), "me")
        assertEquals(listOf(news to 0L), asked)
        follower.onRoom(room(news, rev = 1, by = "me"))
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
    }

    @Test
    fun whoJoinsBeforeTheListIsThereGoesToTheRoomsChannelWhenItComes() = runTest {
        val follower = follower()
        tuner.list.clear()
        tuner.listed = false
        follower.enter(room(sport, rev = 1), "me")
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertTrue("nobody knows yet whether it is missing", moves.isEmpty())
        tuner.listed = true
        tuner.list += sport
        follower.onListChanged()
        assertEquals(listOf(sport), tuner.tuned)
        assertEquals(RoomPlace.TOGETHER, follower.place.value)

        tuner.list.clear()
        tuner.listed = false
        follower.onRoom(room(elsewhere, rev = 2, by = "owner"))
        tuner.listed = true
        follower.onListChanged()
        assertEquals(RoomPlace.MISSING, follower.place.value)
        assertEquals(listOf(RoomMove.NotHere(elsewhere)), moves)
    }

    @Test
    fun aChannelNobodyChoseOffersTheWayBackAndKeepsNobodyApart() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.appTunes(sport)
        follower.onPlaying(sport, byViewer = false)
        advanceTimeBy(60_000)
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertTrue(asked.isEmpty())
        follower.returnToRoom()
        assertEquals(news to RoomPlace.TOGETHER, tuner.playing to follower.place.value)

        // A channel that shows nothing at all is the same.
        follower.viewerTunes(sport)
        follower.onGaveUp()
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals("the room's next channel is followed", film, tuner.playing)
        follower.viewerTunes(sport)
        follower.onGaveUp()
        follower.viewerPlays(news)
        advanceTimeBy(3_001)
        assertEquals("the viewer's next channel is shared", listOf(news to 2L), asked)
        follower.onPlaying(news, byViewer = false)
        assertEquals("its picture came again before the room's answer", RoomPlace.TOGETHER, follower.place.value)
        assertTrue(moves.none { it is RoomMove.WatchingApart })
    }

    @Test
    fun theRoomsOwnChannelFailingHereLeavesThisDeviceWithTheRoom() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.onGaveUp()
        assertEquals(RoomPlace.TOGETHER, follower.place.value)
        follower.viewerPlays(sport)
        follower.back()
        follower.onGaveUp()
        assertEquals("apart on purpose stays that", RoomPlace.APART, follower.place.value)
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
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertTrue(tuner.tuned.isEmpty())
        // Nobody chose to watch apart: the room's next channel is followed as before.
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals(listOf(film), tuner.tuned)
    }

    @Test
    fun aListThatLosesTheChannelPlayingHereOffersTheWayBack() = runTest {
        val follower = follower()
        follower.enter(room(news, rev = 1), "me")
        follower.appTunes(null)
        follower.onListChanged()
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        follower.returnToRoom()
        assertEquals(news to RoomPlace.TOGETHER, tuner.playing to follower.place.value)
        follower.appTunes(null)
        tuner.list.clear()
        follower.onListChanged()
        assertEquals(RoomPlace.MISSING, follower.place.value)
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
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertEquals(listOf(RoomMove.NotTaken(news)), moves)

        connected = false
        follower.returnToRoom()
        follower.viewerPlays(film)
        advanceTimeBy(3_001)
        assertEquals(RoomPlace.ADRIFT, follower.place.value)
        assertEquals(2, moves.size)

        // Nobody chose to watch apart: it leads and follows as before once the connection is back.
        connected = true
        follower.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals(sport to 1L, asked.last())
        advanceTimeBy(6_001)
        follower.onRoom(room(film, rev = 2, by = "owner"))
        assertEquals(film to RoomPlace.TOGETHER, tuner.playing to follower.place.value)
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
        follower.appTunes(news)
        follower.onPlaying(news, byViewer = false)
        follower.onRoom(room(sport, rev = 6, by = "owner"))
        advanceTimeBy(60_000)
        assertTrue(tuner.tuned.isEmpty())
        assertTrue(asked.isEmpty())
        assertEquals(RoomPlace.APART, follower.place.value)
        // The channel that resumes may be the room's.
        follower.appTunes(sport)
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
