package tv.zumros.app.ui.watch

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tv.zumros.app.core.remote.ApiError
import tv.zumros.app.core.remote.ApiResult
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.FakeDictation
import tv.zumros.app.core.speech.Heard
import tv.zumros.app.core.speech.Spoken
import tv.zumros.app.core.speech.SpokenPhase
import tv.zumros.app.core.watch.FakeInboxConnector
import tv.zumros.app.core.watch.FakeRoomConnector
import tv.zumros.app.core.watch.FriendCode
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.MyFriends
import tv.zumros.app.core.watch.MyRooms
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomConnector
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.RoomMember
import tv.zumros.app.core.watch.RoomPlace
import tv.zumros.app.core.watch.WatchService
import tv.zumros.app.core.watch.greets
import tv.zumros.app.core.watch.hasNews
import tv.zumros.app.core.watch.room
import tv.zumros.app.testing.MainDispatcherRule

class WatchViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val news = RoomChannel("Örnek Haber")
    private val sport = RoomChannel("Örnek Spor")
    private val deniz = Person("owner", "Deniz")
    private val invite = RoomInvite("room-1", deniz)

    private val service = FakeWatchService()
    private val player = FakeRoomPlayer(listOf(news, sport), news)
    private val dictation = FakeDictation()
    private val store = ViewModelStore()

    @After
    fun tearDown() = store.clear()

    private fun TestScope.viewModel(): WatchViewModel =
        WatchViewModel(service, player, dictation, clock = { currentTime }, newId = { "id" }).also { store.put("watch", it) }

    private fun TestScope.started(): WatchViewModel = viewModel().also {
        it.onStart()
        it.onAccount(true)
        runCurrent()
    }

    private fun TestScope.joined(joined: Room = room(news, rev = 1)): WatchViewModel {
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        service.join = ApiResult.Ok(joined)
        val viewModel = started()
        viewModel.onJoin(invite)
        runCurrent()
        service.connector.line.hello(joined)
        runCurrent()
        return viewModel
    }

    private val WatchViewModel.now get() = uiState.value

    /** Ends what the test started: a room's connection tries again for ever, and [runTest] waits for what is due. */
    private fun watching(test: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        try {
            test()
        } finally {
            store.clear()
        }
    }

    @Test
    fun nothingShowsWithoutAnAccountOrOnAServerWithoutRooms() = watching {
        val viewModel = viewModel()
        viewModel.onStart()
        viewModel.onOpenWatch()
        runCurrent()
        assertFalse(viewModel.now.available)
        assertNull(viewModel.now.page)
        assertEquals(0, service.asked)

        service.rooms = ApiResult.Failed(ApiError.NotFound)
        viewModel.onAccount(true)
        runCurrent()
        assertFalse(viewModel.now.available)
        viewModel.onOpenWatch()
        assertNull(viewModel.now.page)
    }

    @Test
    fun anInvitationIsToldOnceOverThePictureAndCounted() = watching {
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        service.friends = ApiResult.Ok(MyFriends(incoming = listOf(Person("x", "Ada"))))
        val viewModel = started()
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        assertEquals(2, viewModel.now.waiting)
        advanceTimeBy(8_001)
        assertEquals("one at a time, and none is lost", WatchNotice.WantsToBeFriends("Ada"), viewModel.now.notice)
        advanceTimeBy(8_001)
        assertNull(viewModel.now.notice)
        viewModel.onStop()
        viewModel.onStart()
        runCurrent()
        assertNull(viewModel.now.notice)
        assertEquals(2, viewModel.now.waiting)
    }

    @Test
    fun anInvitationIsToldTheMomentTheServerHasOneWithoutAKeyPress() = watching {
        val viewModel = started()
        val inbox = service.inbox
        inbox.line.greets()
        runCurrent()
        assertEquals("what came before the connection stood is asked for", 2, service.asked)
        assertNull(viewModel.now.notice)
        repeat(20) {
            advanceTimeBy(45_001)
            inbox.line.saysPong()
        }
        assertEquals("a quarter of an hour on one channel, and nothing is asked", 2, service.asked)
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        inbox.line.hasNews()
        runCurrent()
        assertEquals(3, service.asked)
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        assertEquals(1, viewModel.now.waiting)

        service.rooms = ApiResult.Ok(MyRooms())
        inbox.line.hasNews()
        runCurrent()
        assertEquals("taken back", 0, viewModel.now.waiting)
    }

    @Test
    fun theConnectionForNewsStandsOnlyWhileTheAppIsOnScreenAndSignedIn() = watching {
        val inbox = service.inbox
        val viewModel = viewModel()
        viewModel.onAccount(true)
        assertTrue(inbox.lines.isEmpty())
        viewModel.onStart()
        assertEquals(1, inbox.lines.size)
        viewModel.onStop()
        assertTrue(inbox.line.closed)
        viewModel.onStart()
        assertEquals(2, inbox.lines.size)
        viewModel.onAccount(false)
        assertTrue(inbox.line.closed)
        viewModel.onAccount(true)
        assertEquals(3, inbox.lines.size)
        inbox.line.ends(RoomConnector.LOST)
        runCurrent()
        viewModel.onOnline()
        assertEquals("the network is back", 4, inbox.lines.size)
        store.clear()
        assertTrue(inbox.line.closed)
    }

    @Test
    fun newsThatComesWhileTheServerIsAnsweringIsAskedForAfterwards() = watching {
        service.readingMs = 500
        val viewModel = started()
        assertEquals(1, service.asked)
        // This answer was made before the invitation; the word of it arrives first.
        advanceTimeBy(100)
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        service.inbox.line.greets()
        service.inbox.line.hasNews()
        runCurrent()
        assertEquals("one question at a time", 1, service.asked)
        advanceTimeBy(401)
        assertEquals("and one for both words", 2, service.asked)
        assertNull(viewModel.now.notice)
        // The viewer's own question needs no second answer.
        viewModel.onReload()
        advanceTimeBy(501)
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        advanceTimeBy(501)
        assertEquals(2, service.asked)
    }

    @Test
    fun anInvitationWaitsWhileTheViewerCannotSeeIt() = watching {
        val viewModel = started()
        service.inbox.line.greets()
        runCurrent()
        fun arrives(room: String, from: String) {
            val waiting = (service.rooms as ApiResult.Ok).value.invites
            service.rooms = ApiResult.Ok(MyRooms(invites = waiting + RoomInvite(room, Person("id-$from", from))))
            service.inbox.line.hasNews()
            runCurrent()
        }

        // The settings, say, lie over the picture and over any notice on it.
        viewModel.onNoticesShown(false)
        arrives("r1", "Ada")
        assertNull(viewModel.now.notice)
        advanceTimeBy(60_000)
        viewModel.onNoticesShown(true)
        assertEquals(WatchNotice.Invited("Ada"), viewModel.now.notice)
        advanceTimeBy(8_001)

        // A page of Watch Party's own that does not list them.
        viewModel.onOpenWatch()
        runCurrent()
        viewModel.onOpenPage(WatchPage.NewRoom())
        arrives("r2", "Ece")
        assertNull(viewModel.now.notice)
        viewModel.onCovered()
        assertEquals(WatchNotice.Invited("Ece"), viewModel.now.notice)
        advanceTimeBy(8_001)

        // On its first page they are all in sight, so there is nothing left to say.
        viewModel.onOpenWatch()
        runCurrent()
        arrives("r3", "Can")
        viewModel.onWatchBack()
        assertNull(viewModel.now.notice)
        assertEquals(3, viewModel.now.waiting)

        // The update that stands in front of the app goes away again.
        player.listener?.onHeld(true)
        arrives("r4", "Efe")
        assertNull(viewModel.now.notice)
        player.listener?.onHeld(false)
        assertEquals(WatchNotice.Invited("Efe"), viewModel.now.notice)
    }

    @Test
    fun anInvitationToAnotherRoomWaitsUntilThisOneIsLeft() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        val other = RoomInvite("room-2", Person("id-ada", "Ada"))
        service.rooms = ApiResult.Ok(MyRooms(room = room(news, rev = 1), invites = listOf(other)))
        service.inbox.line.greets()
        runCurrent()
        assertNull("the first Right opens this room, not the invitation", viewModel.now.notice)
        assertEquals(1, viewModel.now.waiting)
        viewModel.onLeaveRoom()
        runCurrent()
        assertEquals(WatchNotice.Invited("Ada"), viewModel.now.notice)
    }

    @Test
    fun whatWasAnsweredAndIsAskedAgainIsNewsAgain() = watching {
        val viewModel = started()
        fun arrives(rooms: MyRooms = MyRooms(), friends: MyFriends = MyFriends()) {
            service.rooms = ApiResult.Ok(rooms)
            service.friends = ApiResult.Ok(friends)
            service.inbox.line.hasNews()
            runCurrent()
        }
        service.inbox.line.greets()
        arrives(MyRooms(invites = listOf(invite)))
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        advanceTimeBy(8_001)
        arrives()
        arrives(MyRooms(invites = listOf(invite)))
        assertEquals("taken back and made again", WatchNotice.Invited("Deniz"), viewModel.now.notice)
        advanceTimeBy(8_001)
        viewModel.onDecline(invite)
        runCurrent()
        viewModel.onWatchBack()
        // The next answer already holds the new one: nothing in between says that the first is over.
        arrives(MyRooms(invites = listOf(invite)))
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        advanceTimeBy(8_001)
        service.rooms = ApiResult.Ok(MyRooms())
        service.join = ApiResult.Ok(room(news, rev = 1))
        viewModel.onJoin(invite)
        runCurrent()
        service.connector.line.ends(RoomConnector.NOT_A_MEMBER)
        runCurrent()
        assertEquals(WatchNotice.Removed, viewModel.now.notice)
        arrives(MyRooms(invites = listOf(invite)))
        advanceTimeBy(8_001)
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        advanceTimeBy(8_001)

        val ada = Person("id-ada", "Ada")
        arrives(friends = MyFriends(incoming = listOf(ada)))
        assertEquals(WatchNotice.WantsToBeFriends("Ada"), viewModel.now.notice)
        advanceTimeBy(8_001)
        viewModel.onAnswerRequest(ada, accept = false)
        runCurrent()
        viewModel.onWatchBack()
        arrives(friends = MyFriends(incoming = listOf(ada)))
        assertEquals(WatchNotice.WantsToBeFriends("Ada"), viewModel.now.notice)
    }

    @Test
    fun aDeviceTheServerHasSignedOutLearnsItAtOnce() = watching {
        started()
        service.inbox.line.greets()
        runCurrent()
        service.rooms = ApiResult.Failed(ApiError.Unauthorized)
        service.inbox.line.ends(RoomConnector.SESSION)
        runCurrent()
        assertEquals(1, player.sessionsEnded)
    }

    @Test
    fun withoutTheConnectionAnInvitationIsLookedForAsTheViewerChangesChannelAtMostOnceAMinute() = watching {
        val viewModel = started()
        // A server from before it.
        service.inbox.line.ends(RoomConnector.NOT_A_MEMBER)
        assertEquals(1, service.asked)
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        advanceTimeBy(59_000)
        player.viewerPlays(sport)
        runCurrent()
        assertEquals(1, service.asked)
        advanceTimeBy(3_600_000)
        assertEquals("nothing is asked without the viewer", 1, service.asked)
        player.viewerPlays(news)
        runCurrent()
        assertEquals(2, service.asked)
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        // The channel panel shows the count on the seat icon.
        advanceTimeBy(60_000)
        viewModel.onCovered()
        runCurrent()
        assertEquals(3, service.asked)
    }

    @Test
    fun theCodePageHasACodeAndComingBackFromItShowsWhoUsedIt() = watching {
        val viewModel = started()
        viewModel.onOpenWatch()
        runCurrent()
        viewModel.onOpenPage(WatchPage.MyCode)
        runCurrent()
        assertEquals("ABCD-2345", viewModel.now.friendCode)
        service.friends = ApiResult.Ok(MyFriends(incoming = listOf(deniz), codeExpiresAt = 1))
        viewModel.onWatchBack()
        runCurrent()
        assertEquals(WatchPage.Home, viewModel.now.page)
        assertEquals(listOf(deniz), viewModel.now.requests)
        viewModel.onOpenPage(WatchPage.MyCode)
        runCurrent()
        assertEquals("it still holds", 1, service.codes)
    }

    @Test
    fun aCodeThatHasEndedOrWasReplacedElsewhereIsNotShownAgain() = watching {
        service.friends = ApiResult.Ok(MyFriends(codeExpiresAt = 1))
        val viewModel = started()
        viewModel.onOpenWatch()
        viewModel.onOpenPage(WatchPage.MyCode)
        runCurrent()
        assertEquals("ABCD-2345", viewModel.now.friendCode)
        viewModel.onWatchBack()

        // Ended: the server knows of none.
        service.friends = ApiResult.Ok(MyFriends(codeExpiresAt = null))
        service.code = FriendCode("EFGH-6789", 2)
        viewModel.onOpenWatch()
        runCurrent()
        viewModel.onOpenPage(WatchPage.MyCode)
        runCurrent()
        assertEquals("EFGH-6789", viewModel.now.friendCode)

        // Replaced on the web page, and the server's answer comes with the code already on screen.
        viewModel.onWatchBack()
        service.friends = ApiResult.Ok(MyFriends(codeExpiresAt = 3))
        service.code = FriendCode("JKLM-2345", 4)
        viewModel.onOpenWatch()
        viewModel.onOpenPage(WatchPage.MyCode)
        assertEquals("EFGH-6789", viewModel.now.friendCode)
        runCurrent()
        assertEquals("JKLM-2345" to 3, viewModel.now.friendCode to service.codes)
    }

    @Test
    fun whatWasReadBeforeJoiningDoesNotEndTheRoom() = watching {
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        val viewModel = started()
        service.readingMs = 3_000
        viewModel.onOpenWatch()
        runCurrent()
        val another = RoomInvite("room-2", Person("x", "Ada"))
        service.rooms = ApiResult.Ok(MyRooms(room = room(news, rev = 1), invites = listOf(another)))
        service.join = ApiResult.Ok(room(news, rev = 1))
        viewModel.onJoin(invite)
        runCurrent()
        service.connector.line.hello(room(news, rev = 1))
        advanceTimeBy(10_000)
        assertTrue(viewModel.now.inRoom)
        assertNull(viewModel.now.notice)
        assertEquals("read anew after joining", listOf(another), viewModel.now.invites)
    }

    @Test
    fun whoDeclinedIsNoLongerShownAsInvited() = watching {
        val ege = Person("ege", "Ege")
        val mine = room(news, rev = 1, ownerId = "me")
        val viewModel = joined(mine)
        service.rooms = ApiResult.Ok(MyRooms(room = mine.copy(invited = listOf(ege))))
        service.invite = ApiResult.Ok(mine.copy(invited = listOf(ege)))
        viewModel.onInvite(ege)
        runCurrent()
        // The room's own messages never say who else was asked.
        service.connector.line.room(mine)
        runCurrent()
        assertEquals(listOf(ege), viewModel.now.room?.invited)

        service.rooms = ApiResult.Ok(MyRooms(room = mine))
        viewModel.onOpenPage(WatchPage.People)
        runCurrent()
        assertEquals(emptyList<Person>(), viewModel.now.room?.invited)
    }

    @Test
    fun whoMakesARoomIsItsOwnerBeforeTheRoomSaysSo() = watching {
        service.friends = ApiResult.Ok(MyFriends(friends = listOf(deniz)))
        val viewModel = started()
        service.create = ApiResult.Ok(room(ownerId = "me"))
        viewModel.onOpenPage(WatchPage.NewRoom())
        viewModel.onCreateRoom("Cuma gecesi")
        runCurrent()
        assertEquals(WatchPage.People to true, viewModel.now.page to viewModel.now.isOwner)
    }

    @Test
    fun whoLeavesOnPurposeIsNotToldThatTheRoomIsOver() = watching {
        val viewModel = joined()
        service.whileLeaving = {
            service.connector.line.ends(RoomConnector.NOT_A_MEMBER)
            delay(50)
        }
        viewModel.onOpenPage(WatchPage.Leaving)
        viewModel.onLeaveRoom()
        runCurrent()
        assertNull(viewModel.now.notice)
        advanceTimeBy(51)
        assertEquals(Triple(false, null, null), Triple(viewModel.now.inRoom, viewModel.now.page, viewModel.now.room))
        assertNull(viewModel.now.notice)
    }

    @Test
    fun whoLeavesOnPurposeIsNotToldSoByTheListOfRoomsEither() = watching {
        val viewModel = joined()
        service.rooms = ApiResult.Ok(MyRooms())
        service.readingMs = 20
        service.whileLeaving = { delay(50) }
        viewModel.onOpenPage(WatchPage.People)
        viewModel.onLeaveRoom()
        advanceTimeBy(21)
        assertNull(viewModel.now.notice)
        advanceTimeBy(50)
        assertEquals(Triple(false, null, null), Triple(viewModel.now.inRoom, viewModel.now.page, viewModel.now.room))
        assertNull(viewModel.now.notice)
    }

    @Test
    fun aChannelNobodyChoseHereIsNotTakenForTheRooms() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        player.viewerTunes(sport)
        player.listener?.onGaveUp()
        runCurrent()
        assertEquals(RoomPlace.ADRIFT, viewModel.now.place)
        assertNull(viewModel.now.notice)
        assertFalse(viewModel.now.canGoBack)
        viewModel.onReturnToRoom()
        runCurrent()
        assertEquals(news to RoomPlace.TOGETHER, player.playing to viewModel.now.place)
    }

    @Test
    fun joiningOpensTheRoomAndGoesToItsChannel() = watching {
        val viewModel = joined(room(sport, rev = 3))
        assertEquals(sport, player.playing)
        val state = viewModel.now
        assertTrue(state.inRoom)
        assertEquals(WatchPage.Room, state.page)
        assertEquals(LiveStatus.OPEN, state.status)
        assertEquals(RoomPlace.TOGETHER, state.place)
        assertTrue(state.invites.isEmpty())
        // Back leaves the panel, never the room.
        viewModel.onWatchBack()
        assertNull(viewModel.now.page)
        assertTrue(viewModel.now.inRoom)
        assertFalse(viewModel.now.canGoBack)
    }

    @Test
    fun aRoomOpenedOnThePhoneGetsTheChannelOfTheTvThatJoins() = watching {
        joined(room(channel = null, rev = 0))
        assertEquals("""{"type":"channel","name":"Örnek Haber","ifRev":0}""", service.connector.line.sent.single())
    }

    @Test
    fun theViewersNewChannelFollowsAfterThreeSecondsUnlessBackIsPressed() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        player.viewerPlays(sport)
        runCurrent()
        assertEquals(WatchNotice.RoomFollows, viewModel.now.notice)
        assertTrue("Back is for the room now", viewModel.now.canGoBack)
        viewModel.onWatchBack()
        runCurrent()
        assertEquals(RoomPlace.APART, viewModel.now.place)
        assertEquals(WatchNotice.Apart("Örnek Haber"), viewModel.now.notice)
        advanceTimeBy(10_000)
        assertFalse(viewModel.now.canGoBack)
        assertTrue(service.connector.line.sent.isEmpty())

        viewModel.onReturnToRoom()
        runCurrent()
        assertEquals(news, player.playing)
        player.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals("""{"type":"channel","name":"Örnek Spor","ifRev":1}""", service.connector.line.sent.single())
        assertNull(viewModel.now.notice)
    }

    @Test
    fun backBeforeTheNewChannelsPictureKeepsItHereAndDoesNotLeaveTheApp() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        player.viewerTunes(sport)
        runCurrent()
        assertEquals(RoomPlace.OPENING, viewModel.now.place)
        assertNull("nothing is counted down yet", viewModel.now.notice)
        assertTrue(viewModel.now.canGoBack)
        viewModel.onWatchBack()
        runCurrent()
        assertEquals(WatchNotice.Apart("Örnek Haber"), viewModel.now.notice)
        assertFalse("the next Back is the app's", viewModel.now.canGoBack)
        player.listener?.onPlaying(sport, byViewer = true)
        advanceTimeBy(10_000)
        assertEquals(RoomPlace.APART, viewModel.now.place)
        assertTrue(service.connector.line.sent.isEmpty())
    }

    @Test
    fun aChangeThatNeverReachesTheRoomIsSaidAndTheNextOneIsShared() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        player.viewerPlays(sport)
        advanceTimeBy(1_000)
        service.connector.line.ends(1006)
        advanceTimeBy(2_001)
        assertEquals(RoomPlace.ADRIFT, viewModel.now.place)
        assertEquals(WatchNotice.NotTaken("Örnek Haber"), viewModel.now.notice)
        advanceTimeBy(20_000)
        service.connector.line.hello(room(news, rev = 1))
        runCurrent()
        player.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals("""{"type":"channel","name":"Örnek Spor","ifRev":1}""", service.connector.line.sent.last())
    }

    @Test
    fun backPressedAMomentTooLateDoesNotLeaveTheApp() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        runCurrent()
        assertFalse("on the bare picture Back is the app's", viewModel.now.canGoBack)
        player.viewerPlays(sport)
        advanceTimeBy(3_001)
        assertEquals("the room has gone along", 1, service.connector.line.sent.size)
        assertTrue(viewModel.now.canGoBack)
        viewModel.onWatchBack()
        runCurrent()
        assertEquals(RoomPlace.TOGETHER, viewModel.now.place)
        assertNull(viewModel.now.page)
        advanceTimeBy(2_000)
        assertFalse(viewModel.now.canGoBack)
    }

    @Test
    fun someoneElsesChannelPlaysHereAndIsAnnounced() = watching {
        val viewModel = joined()
        viewModel.onWatchBack()
        service.connector.line.room(room(sport, rev = 2, by = "owner"))
        runCurrent()
        assertEquals(sport, player.playing)
        assertEquals(WatchNotice.ChangedBy("Deniz", "Örnek Spor"), viewModel.now.notice)
        service.connector.line.room(room(RoomChannel("Yalnız Orada"), rev = 3, by = "owner"))
        runCurrent()
        assertEquals(sport, player.playing)
        assertEquals(RoomPlace.MISSING, viewModel.now.place)
        assertEquals(WatchNotice.NotInList("Yalnız Orada"), viewModel.now.notice)
    }

    @Test
    fun anotherPersonsMessageIsShownOverThePictureAndCountedUntilTheRoomIsOpened() = watching {
        val viewModel = joined()
        service.connector.line.chat("1", "owner", "Panel açıkken", 1)
        runCurrent()
        assertNull("the open panel shows it already", viewModel.now.notice)
        viewModel.onWatchBack()
        service.connector.line.chat("2", "me", "Ben", 2)
        runCurrent()
        assertNull(viewModel.now.notice)
        service.connector.line.chat("3", "owner", "Gördün mü?", 3)
        runCurrent()
        assertEquals(WatchNotice.Message("Deniz", "Gördün mü?"), viewModel.now.notice)
        assertEquals(1, viewModel.now.unread)
        viewModel.onOpenWatch()
        assertEquals(WatchPage.Room, viewModel.now.page)
        assertEquals(0, viewModel.now.unread)
        assertNull(viewModel.now.notice)
    }

    @Test
    fun aRoomThatEndsGivesTheAppBackAndSaysWhy() = watching {
        for ((code, notice) in listOf(
            RoomConnector.ROOM_CLOSED to WatchNotice.Closed,
            RoomConnector.NOT_A_MEMBER to WatchNotice.Removed,
        )) {
            store.clear()
            val viewModel = joined()
            service.connector.line.ends(code)
            runCurrent()
            val state = viewModel.now
            assertEquals(notice, state.notice)
            assertFalse(state.inRoom)
            assertNull(state.page)
            assertNull(state.room)
            assertEquals("the picture goes on", news, player.playing)
        }
    }

    @Test
    fun aSessionTheServerEndedSignsTheAppOut() = watching {
        joined()
        service.connector.line.ends(RoomConnector.SESSION)
        runCurrent()
        assertEquals(1, player.sessionsEnded)

        store.clear()
        service.rooms = ApiResult.Failed(ApiError.Unauthorized)
        started()
        assertEquals(2, player.sessionsEnded)
    }

    @Test
    fun anOpenRoomFoundAtStartChangesNothingUntilItIsOpened() = watching {
        service.rooms = ApiResult.Ok(MyRooms(room = room(sport, rev = 7)))
        val viewModel = started()
        assertEquals(WatchNotice.StillOpen("Cuma gecesi"), viewModel.now.notice)
        assertFalse(viewModel.now.inRoom)
        assertTrue(service.connector.lines.isEmpty())

        viewModel.onEnterRoom()
        runCurrent()
        service.connector.line.hello(room(sport, rev = 7))
        runCurrent()
        assertEquals("no channel changes by itself", news, player.playing)
        assertEquals(RoomPlace.APART, viewModel.now.place)
        viewModel.onReturnToRoom()
        assertEquals(sport, player.playing)
    }

    @Test
    fun awayFromTheScreenThereIsNoConnectionAndTheSeatIsKept() = watching {
        val viewModel = joined()
        viewModel.onStop()
        assertTrue(service.connector.line.closed)
        advanceTimeBy(600_000)
        assertEquals(1, service.connector.lines.size)
        service.rooms = ApiResult.Ok(MyRooms(room = room(sport, rev = 2, by = "owner")))
        viewModel.onStart()
        runCurrent()
        assertEquals(2, service.connector.lines.size)
        service.connector.line.hello(room(sport, rev = 2, by = "owner"))
        runCurrent()
        assertTrue(viewModel.now.inRoom)
        assertEquals("the room moved on meanwhile", sport, player.playing)
    }

    @Test
    fun aRoomClosedWhileTheAppWasAwayIsOver() = watching {
        val viewModel = joined()
        viewModel.onStop()
        service.rooms = ApiResult.Ok(MyRooms())
        viewModel.onStart()
        runCurrent()
        assertFalse(viewModel.now.inRoom)
        assertEquals(WatchNotice.Closed, viewModel.now.notice)
    }

    @Test
    fun aRefusalIsSaidOnThePageThatAsked() = watching {
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        val viewModel = started()
        viewModel.onOpenPage(WatchPage.Invitation(invite))
        val answers = listOf(
            ApiError.Rejected(409, "already_in_room") to WatchError.ALREADY_IN_ROOM,
            ApiError.Rejected(409, "room_full") to WatchError.ROOM_FULL,
            ApiError.NotFound to WatchError.INVITE_GONE,
            ApiError.Network to WatchError.OFFLINE,
            ApiError.RateLimited(20) to WatchError.TOO_MANY,
        )
        for ((answer, error) in answers) {
            service.join = ApiResult.Failed(answer)
            viewModel.onJoin(invite)
            assertTrue(viewModel.now.busy)
            runCurrent()
            assertEquals(error, viewModel.now.error)
            assertFalse(viewModel.now.busy)
        }
        assertEquals(WatchPage.Invitation(invite), viewModel.now.page)
        viewModel.onWatchBack()
        assertEquals(WatchPage.Home to null, viewModel.now.page to viewModel.now.error)
    }

    @Test
    fun aFriendsRequestIsAcceptedHere() = watching {
        service.friends = ApiResult.Ok(MyFriends(incoming = listOf(deniz)))
        val viewModel = started()
        assertEquals(WatchNotice.WantsToBeFriends("Deniz"), viewModel.now.notice)
        viewModel.onOpenPage(WatchPage.FriendRequest(deniz))
        viewModel.onAnswerRequest(deniz, accept = true)
        runCurrent()
        assertEquals(listOf("owner" to true), service.answers)
        assertEquals(listOf(deniz), viewModel.now.friends)
        assertTrue(viewModel.now.requests.isEmpty())
        assertEquals(WatchPage.Home, viewModel.now.page)
    }

    @Test
    fun aRoomOpenedHereOffersToInviteFriends() = watching {
        val ege = Person("ege", "Ege")
        service.friends = ApiResult.Ok(MyFriends(friends = listOf(ege)))
        val mine = room(ownerId = "me")
        service.create = ApiResult.Ok(mine)
        val viewModel = started()
        viewModel.onOpenPage(WatchPage.NewRoom(everyoneChooses = false))
        viewModel.onCreateRoom("Film gecesi")
        runCurrent()
        assertEquals("Film gecesi" to false, service.created)
        assertEquals(WatchPage.People, viewModel.now.page)
        service.connector.line.hello(mine)
        runCurrent()
        assertTrue(viewModel.now.isOwner)

        service.invite = ApiResult.Ok(mine.copy(invited = listOf(ege)))
        viewModel.onInvite(ege)
        runCurrent()
        // The room's own messages never name who was invited; the page keeps what it was told.
        service.connector.line.room(mine.copy(channel = news, rev = 1))
        runCurrent()
        assertEquals(news, viewModel.now.room?.channel)
        assertEquals(listOf(ege), viewModel.now.room?.invited)
        // Whoever has come in is no longer waited for.
        service.connector.line.room(mine.copy(members = mine.members + RoomMember(ege.userId, ege.name, owner = false, online = true)))
        runCurrent()
        assertEquals(emptyList<Person>(), viewModel.now.room?.invited)
    }

    @Test
    fun leavingIsTheMembersWayOutAndClosingTheOwners() = watching {
        val member = joined()
        member.onLeaveRoom()
        runCurrent()
        assertEquals(listOf("leave room-1"), service.left)
        assertFalse(member.now.inRoom)
        assertNull(member.now.room)
        assertTrue(service.connector.line.closed)

        store.clear()
        val owner = joined(room(news, rev = 1, ownerId = "me"))
        owner.onLeaveRoom()
        runCurrent()
        assertEquals("close room-1", service.left.last())
    }

    @Test
    fun signingOutEndsEverythingHere() = watching {
        val viewModel = joined()
        viewModel.onAccount(false)
        assertEquals(WatchUiState(), viewModel.now)
        assertTrue(service.connector.line.closed)
        player.viewerPlays(sport)
        advanceTimeBy(60_000)
        assertTrue(service.connector.line.sent.isEmpty())
        assertEquals(WatchUiState(), viewModel.now)
    }

    @Test
    fun aMessageGoesOutAndThePanelReturnsToTheChat() = watching {
        val viewModel = joined()
        viewModel.onOpenPage(WatchPage.Phrases)
        viewModel.onSay("  Hazırım ")
        runCurrent()
        assertEquals("""{"type":"chat","text":"Hazırım","clientMsgId":"id"}""", service.connector.line.sent.single())
        assertEquals(WatchPage.Room, viewModel.now.page)
        assertEquals("Hazırım", viewModel.now.lines.single().text)
        viewModel.onSay("   ")
        assertEquals(1, service.connector.line.sent.size)
    }

    @Test
    fun whatWasTypedWaitsUntilItIsSent() = watching {
        val viewModel = joined()
        viewModel.onOpenPage(WatchPage.Phrases)
        viewModel.onOpenPage(WatchPage.Typing())
        viewModel.onOpenPage(WatchPage.Typing("Gel"))
        viewModel.onWatchBack()
        assertEquals("Back leaves the keyboard first", WatchPage.Phrases, viewModel.now.page)
        assertEquals("Gel", viewModel.now.draft)
        viewModel.onSay("Hazırım")
        assertEquals("a ready phrase is another message", "Gel", viewModel.now.draft)
        viewModel.onOpenPage(WatchPage.Typing(viewModel.now.draft))
        viewModel.onSay("Gel")
        assertEquals("", viewModel.now.draft)
        assertEquals(WatchPage.Room, viewModel.now.page)

        viewModel.onOpenPage(WatchPage.Typing("Yarım"))
        viewModel.onLeaveRoom()
        runCurrent()
        assertEquals("it belonged to that room", "", viewModel.now.draft)
    }

    /** In the room with the microphone open; the clock is past zero, as any real one is. */
    private fun TestScope.speaking(): WatchViewModel {
        val viewModel = joined()
        advanceTimeBy(10_000)
        viewModel.onSpeak()
        runCurrent()
        dictation.hears(Heard.Listening)
        advanceTimeBy(1_000)
        runCurrent()
        return viewModel
    }

    private val said get() = service.connector.line.sent.filter { "\"type\":\"chat\"" in it }

    @Test
    fun aMessageIsSaidReadAndSentWithTheRemote() = watching {
        val viewModel = speaking()
        assertTrue(viewModel.now.canSpeak)
        assertEquals(WatchPage.Speaking(), viewModel.now.page)
        assertEquals(SpokenPhase.LISTENING, viewModel.now.spoken.phase)
        assertTrue("the commentator is not written down", player.quiet)

        dictation.hears(Heard.Words("bu akşam"))
        runCurrent()
        assertEquals("Bu akşam", viewModel.now.spoken.text)
        viewModel.onSpoken()
        assertEquals(1, dictation.finishes)
        dictation.hears(Heard.Done("bu akşam geliyorum"))
        runCurrent()
        assertEquals(Spoken(SpokenPhase.HEARD, "Bu akşam geliyorum"), viewModel.now.spoken)
        assertFalse(player.quiet)
        assertEquals("nothing is sent before the viewer says so", emptyList<String>(), said)

        advanceTimeBy(1_000)
        viewModel.onSay(viewModel.now.spoken.text)
        runCurrent()
        assertEquals(1, said.size)
        assertTrue(said.single(), "Bu akşam geliyorum" in said.single())
        assertEquals(WatchPage.Room, viewModel.now.page)
        assertEquals(Spoken(), viewModel.now.spoken)
    }

    @Test
    fun thePressThatEndsTheSpeakingNeverSendsWhatComesUpUnderIt() = watching {
        val viewModel = speaking()
        dictation.hears(Heard.Done("yanlış anlaşıldı"))
        runCurrent()
        advanceTimeBy(699)
        viewModel.onSay(viewModel.now.spoken.text)
        runCurrent()
        assertEquals(WatchPage.Speaking(), viewModel.now.page)
        assertEquals(emptyList<String>(), said)
        advanceTimeBy(1)
        viewModel.onSay(viewModel.now.spoken.text)
        runCurrent()
        assertEquals(1, said.size)
    }

    @Test
    fun anOkMeantForTheRowBeforeNeitherEndsTheSpeakingNorStartsItAgain() = watching {
        val viewModel = joined()
        advanceTimeBy(10_000)
        viewModel.onSpeak()
        runCurrent()
        advanceTimeBy(200)
        viewModel.onSpoken()
        runCurrent()
        assertEquals("the second press of two", SpokenPhase.OPENING, viewModel.now.spoken.phase)
        assertEquals(0, dictation.finishes)

        // The service opens late: that is no other row.
        advanceTimeBy(1_000)
        dictation.hears(Heard.Listening)
        runCurrent()
        viewModel.onSpoken()
        assertEquals(1, dictation.finishes)
        dictation.hears(Heard.Failed(DictationProblem.NOTHING_HEARD, 7))
        runCurrent()

        advanceTimeBy(300)
        viewModel.onSpeak()
        runCurrent()
        assertEquals("the reason stays to be read", SpokenPhase.FAILED, viewModel.now.spoken.phase)
        assertEquals(1, dictation.starts)
        advanceTimeBy(400)
        viewModel.onSpeak()
        runCurrent()
        assertEquals(SpokenPhase.OPENING, viewModel.now.spoken.phase)
        assertEquals(2, dictation.starts)
    }

    @Test
    fun whatWasHeardWaitsWhileTheAppIsAway() = watching {
        val viewModel = speaking()
        dictation.hears(Heard.Done("bu akşam geliyorum"))
        runCurrent()
        viewModel.onStop()
        runCurrent()
        assertFalse(dictation.listening)
        service.rooms = ApiResult.Ok(MyRooms(room = room(news, rev = 1)))
        viewModel.onStart()
        runCurrent()
        assertEquals(WatchPage.Speaking(), viewModel.now.page)
        assertEquals(Spoken(SpokenPhase.HEARD, "Bu akşam geliyorum"), viewModel.now.spoken)
    }

    @Test
    fun aFailedTryByVoiceLeavesWhatWasTypedToTheKeys() = watching {
        val viewModel = joined()
        advanceTimeBy(10_000)
        viewModel.onOpenPage(WatchPage.Typing("Selam"))
        viewModel.onWatchBack()
        viewModel.onOpenPage(WatchPage.Room)
        viewModel.onSpeak()
        runCurrent()
        dictation.hears(Heard.Failed(DictationProblem.OFFLINE, 2))
        runCurrent()
        assertEquals("another message, so without the typed one", "", viewModel.now.spoken.text)
        assertEquals("Selam", viewModel.now.forKeyboard)

        viewModel.onOpenPage(WatchPage.Typing(viewModel.now.forKeyboard))
        assertEquals("Selam", viewModel.now.draft)
    }

    @Test
    fun anUpdateInFrontOfTheAppClosesTheMicrophone() = watching {
        val viewModel = speaking()
        player.listener?.onHeld(true)
        runCurrent()
        assertFalse(dictation.listening)
        assertFalse(player.quiet)
        assertNull(viewModel.now.page)
    }

    @Test
    fun theMicrophoneIsAskedForOnceTheViewerWantsToSpeakAndNotBefore() = watching {
        dictation.allowed = false
        val asked = mutableListOf<Unit>()
        val viewModel = joined()
        backgroundScope.launch { viewModel.microphoneAsked.collect { asked += it } }
        runCurrent()
        assertEquals(0, asked.size)

        viewModel.onSpeak()
        runCurrent()
        assertEquals(1, asked.size)
        assertEquals(SpokenPhase.ASKING, viewModel.now.spoken.phase)
        assertEquals(0, dictation.starts)
        assertFalse(player.quiet)

        viewModel.onMicrophone(allowed = false)
        runCurrent()
        assertEquals(DictationProblem.NOT_ALLOWED, viewModel.now.spoken.problem)
        advanceTimeBy(1_000)
        viewModel.onSpeak()
        runCurrent()
        assertEquals("trying again asks again", 2, asked.size)

        viewModel.onMicrophone(allowed = true)
        runCurrent()
        assertEquals(1, dictation.starts)
        assertEquals(SpokenPhase.OPENING, viewModel.now.spoken.phase)
    }

    @Test
    fun theQuestionForTheMicrophoneMayCoverTheWholeApp() = watching {
        dictation.allowed = false
        val viewModel = joined()
        viewModel.onSpeak()
        runCurrent()
        service.rooms = ApiResult.Ok(MyRooms(room = room(news, rev = 1)))
        viewModel.onStop()
        runCurrent()
        assertEquals(WatchPage.Speaking(), viewModel.now.page)
        viewModel.onStart()
        viewModel.onMicrophone(allowed = true)
        runCurrent()
        assertEquals(1, dictation.starts)
        assertEquals(SpokenPhase.OPENING, viewModel.now.spoken.phase)
    }

    @Test
    fun anAnswerThatComesAfterTheViewerHasGoneElsewhereOpensNoMicrophone() = watching {
        dictation.allowed = false
        val viewModel = joined()
        viewModel.onSpeak()
        viewModel.onWatchBack()
        assertEquals(WatchPage.Room, viewModel.now.page)
        viewModel.onMicrophone(allowed = true)
        runCurrent()
        assertEquals(0, dictation.starts)
        assertEquals(WatchPage.Room, viewModel.now.page)
    }

    @Test
    fun whateverClosesThePageClosesTheMicrophone() = watching {
        val viewModel = speaking()
        fun again() {
            if (viewModel.now.page == null) viewModel.onOpenWatch()
            viewModel.onSpeak()
            runCurrent()
            dictation.hears(Heard.Listening)
            runCurrent()
            assertTrue(dictation.listening && player.quiet)
        }

        fun closed(by: String) {
            runCurrent()
            assertFalse(by, dictation.listening)
            assertFalse(by, player.quiet)
            assertEquals(by, Spoken(), viewModel.now.spoken)
        }

        viewModel.onWatchBack()
        closed("Back")
        assertEquals(WatchPage.Room, viewModel.now.page)
        again()
        viewModel.onCovered()
        closed("another screen of the app")
        again()
        viewModel.onStop()
        closed("the app has left the screen")
        assertEquals("and does not listen when it is back", WatchPage.Room, viewModel.now.page)
        service.rooms = ApiResult.Ok(MyRooms(room = room(news, rev = 1)))
        viewModel.onStart()
        runCurrent()
        service.connector.line.hello(room(news, rev = 1))
        runCurrent()
        again()
        service.connector.line.ends(4404)
        closed("the end of the room")
        assertNull(viewModel.now.page)
        viewModel.onSpeak()
        runCurrent()
        assertNull("nobody is there to hear it", viewModel.now.page)
        assertEquals(4, dictation.starts)
    }

    @Test
    fun whatWasTypedGoesOnByVoiceAndBackAgainUnderTheKeys() = watching {
        val viewModel = joined()
        advanceTimeBy(10_000)
        viewModel.onOpenPage(WatchPage.Typing("Selam"))
        viewModel.onSpeak()
        runCurrent()
        assertEquals(WatchPage.Speaking(WatchPage.Typing("Selam")), viewModel.now.page)
        dictation.hears(Heard.Words("nasılsın"))
        runCurrent()
        assertEquals("Selam nasılsın", viewModel.now.spoken.text)

        viewModel.onWatchBack()
        runCurrent()
        assertEquals("what was not wanted is gone, what was typed stays", WatchPage.Typing("Selam"), viewModel.now.page)

        viewModel.onSpeak()
        runCurrent()
        dictation.hears(Heard.Done("nasılsın"))
        runCurrent()
        viewModel.onOpenPage(WatchPage.Typing(viewModel.now.spoken.text))
        assertEquals("Selam nasılsın", viewModel.now.draft)

        viewModel.onSpeak()
        runCurrent()
        dictation.hears(Heard.Done("bugün"))
        runCurrent()
        advanceTimeBy(1_000)
        viewModel.onSay(viewModel.now.spoken.text)
        runCurrent()
        assertTrue(said.single(), "Selam nasılsın bugün" in said.single())
        assertEquals("sent, so nothing of it waits", "", viewModel.now.draft)
    }

    @Test
    fun withoutASpeechServiceOrARoomNothingListens() = watching {
        dictation.available = false
        val viewModel = joined()
        assertFalse(viewModel.now.canSpeak)
        viewModel.onSpeak()
        runCurrent()
        assertEquals(WatchPage.Room, viewModel.now.page)
        assertEquals(0, dictation.starts)
        store.clear()

        dictation.available = true
        service.rooms = ApiResult.Ok(MyRooms())
        val outside = started()
        outside.onSpeak()
        runCurrent()
        assertNull(outside.now.page)
        assertEquals(0, dictation.starts)
    }
}

private class FakeRoomPlayer(private val list: List<RoomChannel>, override var playing: RoomChannel?) : RoomPlayer {
    override var listener: RoomPlayer.Listener? = null
    override val listed = true
    var sessionsEnded = 0
    var quiet = false

    override fun quiet(on: Boolean) {
        quiet = on
    }

    override fun has(channel: RoomChannel) = channel in list
    override fun isPlaying(channel: RoomChannel) = channel == playing
    override fun tune(channel: RoomChannel) = has(channel).also { if (it) playing = channel }
    override fun onSessionEnded() {
        sessionsEnded++
    }

    fun viewerPlays(channel: RoomChannel) {
        viewerTunes(channel)
        listener?.onPlaying(channel, byViewer = true)
    }

    fun viewerTunes(channel: RoomChannel) {
        listener?.onLeaving()
        playing = channel
        listener?.onTuned(byViewer = true)
    }
}

private class FakeWatchService(val connector: FakeRoomConnector = FakeRoomConnector()) : WatchService, RoomConnector by connector {
    var rooms: ApiResult<MyRooms> = ApiResult.Ok(MyRooms())
    var friends: ApiResult<MyFriends> = ApiResult.Ok(MyFriends())
    var join: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var create: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var invite: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var code = FriendCode("ABCD-2345", 1)
    var codes = 0
    var asked = 0

    /** How long an answer about rooms is on its way after it was made. */
    var readingMs = 0L
    var whileLeaving: suspend () -> Unit = {}
    var created: Pair<String, Boolean>? = null
    val left = mutableListOf<String>()
    val answers = mutableListOf<Pair<String, Boolean>>()
    val inbox = FakeInboxConnector()

    override fun openInbox(listener: RoomConnector.Listener) = inbox.openInbox(listener)

    override suspend fun rooms(): ApiResult<MyRooms> {
        asked++
        return rooms.also { delay(readingMs) }
    }

    override suspend fun friends() = friends
    override suspend fun createRoom(name: String, everyoneChooses: Boolean) = create.also { created = name to everyoneChooses }
    override suspend fun join(roomId: String) = join
    override suspend fun leave(roomId: String): ApiResult<Unit> {
        whileLeaving()
        left += "leave $roomId"
        return ApiResult.Ok(Unit)
    }

    override suspend fun close(roomId: String) = ApiResult.Ok(Unit).also { left += "close $roomId" }
    override suspend fun invite(roomId: String, userId: String) = invite
    override suspend fun declineInvite(roomId: String) = ApiResult.Ok(Unit)
    override suspend fun createFriendCode() = ApiResult.Ok(code).also { codes++ }
    override suspend fun answerFriend(userId: String, accept: Boolean) = ApiResult.Ok(Unit).also { answers += userId to accept }
}
