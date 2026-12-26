package tv.zumros.app.ui.watch

import androidx.lifecycle.ViewModelStore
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
    private val store = ViewModelStore()

    @After
    fun tearDown() = store.clear()

    private fun TestScope.viewModel(): WatchViewModel =
        WatchViewModel(service, player, clock = { currentTime }, newId = { "id" }).also { store.put("watch", it) }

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

    @Test
    fun nothingShowsWithoutAnAccountOrOnAServerWithoutRooms() = runTest(mainDispatcherRule.dispatcher) {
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
    fun anInvitationIsToldOnceOverThePictureAndCounted() = runTest(mainDispatcherRule.dispatcher) {
        service.rooms = ApiResult.Ok(MyRooms(invites = listOf(invite)))
        service.friends = ApiResult.Ok(MyFriends(incoming = listOf(Person("x", "Ada"))))
        val viewModel = started()
        assertEquals(WatchNotice.Invited("Deniz"), viewModel.now.notice)
        assertEquals(2, viewModel.now.waiting)
        advanceTimeBy(8_001)
        assertNull(viewModel.now.notice)
        viewModel.onStop()
        viewModel.onStart()
        runCurrent()
        assertNull(viewModel.now.notice)
        assertEquals(2, viewModel.now.waiting)
    }

    @Test
    fun anInvitationIsLookedForWhenTheViewerChangesChannelAtMostOnceAMinuteAndNeverByItself() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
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
    fun theCodePageHasACodeAndComingBackFromItShowsWhoUsedIt() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onOpenWatch()
        runCurrent()
        viewModel.onOpenPage(WatchPage.MyCode)
        runCurrent()
        assertEquals("ABCD-2345", viewModel.now.friendCode)
        service.friends = ApiResult.Ok(MyFriends(incoming = listOf(deniz)))
        viewModel.onWatchBack()
        runCurrent()
        assertEquals(WatchPage.Home, viewModel.now.page)
        assertEquals(listOf(deniz), viewModel.now.requests)
    }

    @Test
    fun joiningOpensTheRoomAndGoesToItsChannel() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aRoomOpenedOnThePhoneGetsTheChannelOfTheTvThatJoins() = runTest(mainDispatcherRule.dispatcher) {
        joined(room(channel = null, rev = 0))
        assertEquals("""{"type":"channel","name":"Örnek Haber","ifRev":0}""", service.connector.line.sent.single())
    }

    @Test
    fun theViewersNewChannelFollowsAfterThreeSecondsUnlessBackIsPressed() = runTest(mainDispatcherRule.dispatcher) {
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
    fun backPressedAMomentTooLateDoesNotLeaveTheApp() = runTest(mainDispatcherRule.dispatcher) {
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
    fun someoneElsesChannelPlaysHereAndIsAnnounced() = runTest(mainDispatcherRule.dispatcher) {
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
    fun anotherPersonsMessageIsShownOverThePictureAndCountedUntilTheRoomIsOpened() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aRoomThatEndsGivesTheAppBackAndSaysWhy() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aSessionTheServerEndedSignsTheAppOut() = runTest(mainDispatcherRule.dispatcher) {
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
    fun anOpenRoomFoundAtStartChangesNothingUntilItIsOpened() = runTest(mainDispatcherRule.dispatcher) {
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
    fun awayFromTheScreenThereIsNoConnectionAndTheSeatIsKept() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aRoomClosedWhileTheAppWasAwayIsOver() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = joined()
        viewModel.onStop()
        service.rooms = ApiResult.Ok(MyRooms())
        viewModel.onStart()
        runCurrent()
        assertFalse(viewModel.now.inRoom)
        assertEquals(WatchNotice.Closed, viewModel.now.notice)
    }

    @Test
    fun aRefusalIsSaidOnThePageThatAsked() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aFriendsRequestIsAcceptedHere() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aRoomOpenedHereOffersToInviteFriends() = runTest(mainDispatcherRule.dispatcher) {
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
    fun leavingIsTheMembersWayOutAndClosingTheOwners() = runTest(mainDispatcherRule.dispatcher) {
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
    fun signingOutEndsEverythingHere() = runTest(mainDispatcherRule.dispatcher) {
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
    fun aMessageGoesOutAndThePanelReturnsToTheChat() = runTest(mainDispatcherRule.dispatcher) {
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
    fun whatWasTypedWaitsUntilItIsSent() = runTest(mainDispatcherRule.dispatcher) {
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
}

private class FakeRoomPlayer(private val list: List<RoomChannel>, override var playing: RoomChannel?) : RoomPlayer {
    override var listener: RoomPlayer.Listener? = null
    var sessionsEnded = 0

    override fun has(channel: RoomChannel) = channel in list
    override fun isPlaying(channel: RoomChannel) = channel == playing
    override fun tune(channel: RoomChannel) = has(channel).also { if (it) playing = channel }
    override fun onSessionEnded() {
        sessionsEnded++
    }

    fun viewerPlays(channel: RoomChannel) {
        playing = channel
        listener?.onPlaying(channel, byViewer = true)
    }
}

private class FakeWatchService(val connector: FakeRoomConnector = FakeRoomConnector()) : WatchService, RoomConnector by connector {
    var rooms: ApiResult<MyRooms> = ApiResult.Ok(MyRooms())
    var friends: ApiResult<MyFriends> = ApiResult.Ok(MyFriends())
    var join: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var create: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var invite: ApiResult<Room> = ApiResult.Failed(ApiError.NotFound)
    var asked = 0
    var created: Pair<String, Boolean>? = null
    val left = mutableListOf<String>()
    val answers = mutableListOf<Pair<String, Boolean>>()

    override suspend fun rooms() = rooms.also { asked++ }
    override suspend fun friends() = friends
    override suspend fun createRoom(name: String, everyoneChooses: Boolean) = create.also { created = name to everyoneChooses }
    override suspend fun join(roomId: String) = join
    override suspend fun leave(roomId: String) = ApiResult.Ok(Unit).also { left += "leave $roomId" }
    override suspend fun close(roomId: String) = ApiResult.Ok(Unit).also { left += "close $roomId" }
    override suspend fun invite(roomId: String, userId: String) = invite
    override suspend fun declineInvite(roomId: String) = ApiResult.Ok(Unit)
    override suspend fun createFriendCode() = ApiResult.Ok(FriendCode("ABCD-2345", 1))
    override suspend fun answerFriend(userId: String, accept: Boolean) = ApiResult.Ok(Unit).also { answers += userId to accept }
}
