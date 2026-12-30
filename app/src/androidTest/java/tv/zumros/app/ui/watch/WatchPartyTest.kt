package tv.zumros.app.ui.watch

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.Spoken
import tv.zumros.app.core.speech.SpokenPhase
import tv.zumros.app.core.watch.ChatLine
import tv.zumros.app.core.watch.LineState
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.MESSAGE_MAX
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.REACTIONS
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.RoomMember
import tv.zumros.app.core.watch.RoomPlace
import tv.zumros.app.core.watch.ShownReaction
import tv.zumros.app.ui.NoOpActions
import tv.zumros.app.ui.Overlay
import tv.zumros.app.ui.Remote
import tv.zumros.app.ui.ScreenLayout
import tv.zumros.app.ui.TAG_PLAYER
import tv.zumros.app.ui.TV_CANVAS_HEIGHT
import tv.zumros.app.ui.TV_CANVAS_WIDTH
import tv.zumros.app.ui.TunedChannel
import tv.zumros.app.ui.TvScreen
import tv.zumros.app.ui.TvUiState
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_SEARCH
import tv.zumros.app.ui.channels.TAG_WATCH_ENTRY
import tv.zumros.app.ui.channels.TAG_WATCH_WAITING
import tv.zumros.app.ui.components.keyTag
import tv.zumros.app.ui.guideOf
import tv.zumros.app.ui.isRoseGold
import tv.zumros.app.ui.lineupOf
import tv.zumros.app.ui.player.TAG_BANNER
import tv.zumros.app.ui.player.TAG_BANNER_ROOM
import tv.zumros.app.ui.player.TAG_ERROR_PANEL
import tv.zumros.app.ui.press
import tv.zumros.app.ui.testChannels
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosTheme

/** Watch Party over the playing picture, driven with the remote's keys only, on the TV canvas. */
@RunWith(AndroidJUnit4::class)
class WatchPartyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = testChannels(12)
    private val deniz = Person("u-deniz", "Deniz")
    private val invite = RoomInvite("room-1", deniz)
    private val room = Room(
        id = "room-1",
        name = "Cuma gecesi",
        ownerId = "u-deniz",
        everyoneChooses = true,
        expiresAt = 1_798_000_000_000,
        channel = RoomChannel("Channel 1", "ch1"),
        rev = 1,
        channelBy = null,
        members = listOf(
            RoomMember("u-deniz", "Deniz", owner = true, online = true),
            RoomMember("u-ada", "Ada", owner = false, online = true),
        ),
        invited = emptyList(),
    )
    private val inRoom = WatchUiState(
        available = true,
        loaded = true,
        you = "u-ada",
        room = room,
        inRoom = true,
        status = LiveStatus.OPEN,
        page = WatchPage.Room,
    )

    private val harness = Harness()

    private fun show(watch: WatchUiState, banner: Boolean = false, layout: ScreenLayout = ScreenLayout.Tv) {
        harness.app = harness.app.copy(bannerVisible = banner)
        harness.watch = watch
        composeRule.setContent {
            ZumrosTheme {
                Box(Modifier.requiredSize(TV_CANVAS_WIDTH, TV_CANVAS_HEIGHT)) {
                    TvScreen(
                        state = harness.app,
                        actions = harness.appActions,
                        onAttachSurface = {},
                        onDetachSurface = {},
                        layout = layout,
                        watch = WatchSide(harness.watch, harness),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun focused(tag: String) = composeRule.onNodeWithTag(tag).assertIsFocused()

    @Test
    fun rightTwiceOpensWatchPartyAndUpStillChangesChannel() {
        show(WatchUiState(available = true, loaded = true))
        composeRule.press(Remote.Right)
        assertNull("the first press shows the banner", harness.watch.page)
        composeRule.onNodeWithTag(TAG_BANNER).assertIsDisplayed()
        composeRule.press(Remote.Up)
        assertEquals(listOf(1), harness.steps)
        composeRule.press(Remote.Right)
        assertEquals(WatchPage.Home, harness.watch.page)
        focused(TAG_WATCH_NEW_ROOM)
        // The page has the keys now.
        composeRule.press(Remote.Up, Remote.Down)
        assertEquals(listOf(1), harness.steps)
        harness.back()
        composeRule.waitForIdle()
        focused(TAG_PLAYER)
    }

    @Test
    fun withoutWatchPartyRightOnlyShowsTheBanner() {
        show(WatchUiState(available = false))
        composeRule.press(Remote.Right, Remote.Right)
        assertNull(harness.watch.page)
        composeRule.press(Remote.Ok)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_WATCH_ENTRY).assertDoesNotExist()
    }

    @Test
    fun aPhoneShowsNothingOfIt() {
        show(inRoom, layout = ScreenLayout(touch = true, compact = false))
        composeRule.onNodeWithTag(TAG_ROOM_PANEL).assertDoesNotExist()
    }

    @Test
    fun theSeatIconInTheChannelPanelOpensItAndCountsWhatWaits() {
        show(WatchUiState(available = true, loaded = true, invites = listOf(invite), requests = listOf(Person("x", "Ege"))))
        composeRule.press(Remote.Ok)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertIsDisplayed()
        // An invitation and a request.
        composeRule.onNodeWithTag(TAG_WATCH_WAITING).assertIsDisplayed().assertTextEquals("2")
        // From the playing channel, Left opens the categories; above them stand the panel's three icons.
        composeRule.press(Remote.Left, Remote.Up)
        focused(TAG_SEARCH)
        composeRule.press(Remote.Left)
        focused(TAG_WATCH_ENTRY)
        composeRule.onNodeWithText("Watch Party · Kısayol: yayında iki kez Sağ").assertIsDisplayed()
        // A focused card is drawn above what stands beside it; the count stays on top all the same.
        val count = composeRule.onNodeWithTag(TAG_WATCH_WAITING).captureToImage().toPixelMap()
        val filled = (0 until count.height).sumOf { y -> (0 until count.width).count { x -> count[x, y].isRoseGold() } }
        assertTrue("the focused icon covers its count: $filled of ${count.width * count.height}", filled * 2 > count.width * count.height)
        composeRule.press(Remote.Ok)
        assertEquals(Overlay.NONE, harness.app.overlay)
        composeRule.onNodeWithTag(TAG_WATCH_HOME).assertIsDisplayed()
        focused(TAG_WATCH_TICKET)
    }

    @Test
    fun everythingOnHomeFitsAndDownReachesARequestFirst() {
        show(
            WatchUiState(
                available = true,
                loaded = true,
                invites = listOf(invite, RoomInvite("room-2", Person("u-ege", "Ege"))),
                requests = listOf(Person("u-can", "Can")),
                friends = listOf(deniz, Person("u-ege", "Ege")),
                page = WatchPage.Home,
            ),
        )
        composeRule.onNodeWithTag(TAG_WATCH_RELOAD).assertHeightIsAtLeast(ZumrosDimens.ButtonMinHeight)
        composeRule.onNodeWithTag(TAG_WATCH_CODE).assertHeightIsEqualTo(ZumrosDimens.WatchPersonHeight)
        composeRule.onNode(isFocused()).assert(hasTestTag(TAG_WATCH_TICKET)).assertTextContains("Deniz")
        composeRule.press(Remote.Down, Remote.Down)
        focused(personTag("u-can"))
        composeRule.press(Remote.Up, Remote.Left, Remote.Left)
        focused(TAG_WATCH_NEW_ROOM)
        composeRule.press(Remote.Down)
        focused(personTag("u-can"))
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.FriendRequest(Person("u-can", "Can")), harness.watch.page)
    }

    @Test
    fun anInvitationThatArrivesOnHomeTakesTheFocusOnlyFromAHandThatHasNotMoved() {
        fun home(vararg invites: RoomInvite) = harness.watch.copy(invites = invites.toList())
        val ege = RoomInvite("room-2", Person("u-ege", "Ege"))
        show(WatchUiState(available = true, loaded = true, friends = listOf(deniz), page = WatchPage.Home))
        focused(TAG_WATCH_NEW_ROOM)
        harness.watch = home(invite)
        composeRule.waitForIdle()
        focused(TAG_WATCH_TICKET)

        composeRule.press(Remote.Down)
        focused(personTag("u-deniz"))
        harness.watch = home(ege, invite)
        composeRule.waitForIdle()
        focused(personTag("u-deniz"))

        // Whoever asks for news wants to see it.
        composeRule.press(Remote.Up, Remote.Up)
        focused(TAG_WATCH_RELOAD)
        composeRule.press(Remote.Ok)
        harness.watch = home(invite)
        composeRule.waitForIdle()
        composeRule.onNode(isFocused()).assert(hasTestTag(TAG_WATCH_TICKET)).assertTextContains("Deniz")
    }

    @Test
    fun anInvitationTakenBackUnderTheFocusLeavesItOnWhatIsFirstNow() {
        show(WatchUiState(available = true, loaded = true, invites = listOf(invite), page = WatchPage.Home))
        composeRule.press(Remote.Left)
        focused(TAG_WATCH_NEW_ROOM)
        composeRule.press(Remote.Right)
        focused(TAG_WATCH_TICKET)
        harness.watch = harness.watch.copy(invites = emptyList())
        composeRule.waitForIdle()
        focused(TAG_WATCH_NEW_ROOM)
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.NewRoom(), harness.watch.page)
    }

    @Test
    fun anInvitationIsAcceptedWithTwoPresses() {
        show(WatchUiState(available = true, loaded = true, invites = listOf(invite), page = WatchPage.Home))
        focused(TAG_WATCH_TICKET)
        composeRule.press(Remote.Ok)
        composeRule.onNodeWithText("Deniz seni odasına davet etti").assertIsDisplayed()
        focused(TAG_WATCH_YES)
        composeRule.press(Remote.Ok)
        assertEquals(listOf("join room-1"), harness.done)
        composeRule.press(Remote.Right, Remote.Ok)
        assertEquals("decline room-1", harness.done.last())
    }

    @Test
    fun aRoomIsOpenedWithAReadyNameAndWhoMayChooseTheChannel() {
        show(WatchUiState(available = true, loaded = true, page = WatchPage.NewRoom()))
        focused(roomNameTag(0))
        composeRule.press(Remote.Down, Remote.Down, Remote.Down, Remote.Down)
        focused(TAG_WATCH_WHO_CHOOSES)
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.NewRoom(everyoneChooses = false), harness.watch.page)
        focused(TAG_WATCH_WHO_CHOOSES)
        composeRule.press(Remote.Up, Remote.Ok)
        assertEquals(listOf("create Dizi akşamı"), harness.done)
    }

    @Test
    fun inTheRoomAReactionIsOnePressAndAMessageThree() {
        show(inRoom.copy(lastReaction = REACTIONS[2]))
        composeRule.onNodeWithTag(TAG_ROOM_STATUS).assertTextEquals("2 kişi · Aynı kanaldasın")
        focused(reactionTag(REACTIONS[2]))
        composeRule.press(Remote.Ok, Remote.Right, Remote.Ok)
        assertEquals(listOf("react ${REACTIONS[2]}", "react ${REACTIONS[3]}"), harness.done)
        focused(reactionTag(REACTIONS[3]))
        composeRule.press(Remote.Down)
        focused(TAG_ROOM_WRITE)
        composeRule.press(Remote.Ok)
        focused(phraseTag(0))
        composeRule.press(Remote.Down, Remote.Ok)
        assertEquals("say Bir dakika, geliyorum", harness.done.last())
        assertEquals(emptyList<Int>(), harness.steps)
    }

    @Test
    fun aMessageIsTypedWithTheRemote() {
        show(inRoom.copy(page = WatchPage.Typing()))
        focused(keyTag("A"))
        composeRule.press(Remote.Ok, Remote.Right, Remote.Right, Remote.Right, Remote.Right, Remote.Ok)
        composeRule.onNodeWithTag(TAG_ROOM_TYPED).assertIsDisplayed()
        assertEquals(WatchPage.Typing("Ad"), harness.watch.page)
        composeRule.press(*Array(7) { Remote.Down }, Remote.Right, Remote.Ok)
        assertEquals("say Ad", harness.done.last())
    }

    @Test
    fun theKeyboardOpensAgainWithWhatWasTyped() {
        show(inRoom.copy(page = WatchPage.Phrases, draft = "Gel"))
        focused(TAG_ROOM_KEYBOARD)
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.Typing("Gel"), harness.watch.page)
        composeRule.onNodeWithTag(TAG_ROOM_TYPED).assertIsDisplayed()
    }

    @Test
    fun whoeverWatchesApartIsOfferedTheWayBackFirst() {
        show(inRoom.copy(place = RoomPlace.APART))
        composeRule.onNodeWithTag(TAG_ROOM_RETURN).assertIsDisplayed()
        focused(TAG_ROOM_RETURN)
        composeRule.press(Remote.Ok)
        assertEquals(listOf("return"), harness.done)
        harness.watch = harness.watch.copy(place = RoomPlace.TOGETHER)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ROOM_RETURN).assertDoesNotExist()
        focused(reactionTag(REACTIONS.first()))

        // The viewer's new channel has no picture yet: that is said, with nothing to go back from.
        harness.watch = harness.watch.copy(place = RoomPlace.OPENING)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Kanal açılıyor…", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_ROOM_RETURN).assertDoesNotExist()

        // Out of step without having meant it: the way back is there and takes nobody's focus.
        harness.watch = harness.watch.copy(place = RoomPlace.ADRIFT)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Odanın kanalında değilsin", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_ROOM_RETURN).assertIsDisplayed()
        focused(reactionTag(REACTIONS.first()))
    }

    @Test
    fun theChatShowsTheNewestLineAndWalksBackToTheOldest() {
        val lines = (1..40).map { ChatLine("$it", "", if (it % 5 == 0) "u-ada" else "u-deniz", "Mesaj $it", it.toLong(), LineState.SENT) }
        show(inRoom.copy(lines = lines))
        said("Mesaj 40").assertIsDisplayed()
        composeRule.press(Remote.Up)
        repeat(40) { if (!said("Mesaj 1").isDisplayed()) composeRule.press(Remote.Up) }
        said("Mesaj 1").assertIsDisplayed()
        focused(TAG_ROOM_CHAT)
        // Past the oldest line, Up leaves the chat for the panel's header; what is new shows again.
        composeRule.press(Remote.Up, Remote.Up)
        focused(TAG_ROOM_PEOPLE)
        said("Mesaj 40").assertIsDisplayed()
    }

    @Test
    fun aNewMessageDoesNotTakeAwayTheOlderOnesBeingRead() {
        fun line(n: Int) = ChatLine("$n", "", "u-deniz", "Mesaj $n", n.toLong(), LineState.SENT)
        val lines = (1..40).map(::line)
        show(inRoom.copy(lines = lines))
        composeRule.press(Remote.Up, Remote.Up, Remote.Up, Remote.Up)
        focused(TAG_ROOM_CHAT)
        val read = (1..40).filter { said("Mesaj $it").isDisplayed() }
        assertTrue("$read", read.size > 2 && read.last() < 40)

        harness.watch = harness.watch.copy(lines = lines + line(41))
        composeRule.waitForIdle()
        said("Mesaj ${read[1]}").assertIsDisplayed()
        said("Mesaj 41").assertDoesNotExist()

        // Down to the end again, where a new one is shown at once.
        repeat(40) { if (!said("Mesaj 41").isDisplayed()) composeRule.press(Remote.Down) }
        harness.watch = harness.watch.copy(lines = lines + line(41) + line(42))
        composeRule.waitForIdle()
        said("Mesaj 42").assertIsDisplayed()
        focused(TAG_ROOM_CHAT)
    }

    @Test
    fun aLongMessageIsShownWholeWhileTheChatHasFocus() {
        val long = "Bu mesaj sığmayacak kadar uzun ".repeat(12).trim()
        show(inRoom.copy(lines = listOf(ChatLine("1", "", "u-deniz", long, 1, LineState.SENT))))
        assertEquals(4 to true, rowsOf(long))
        composeRule.press(Remote.Up)
        focused(TAG_ROOM_CHAT)
        val (rows, cut) = rowsOf(long)
        assertTrue("$rows rows", rows > 4 && !cut)
        composeRule.press(Remote.Down)
        assertEquals(4 to true, rowsOf(long))
    }

    /** One line of the chat, which is a single button to everyone else. */
    private fun said(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true)

    /** How many rows of [text] are drawn, and whether it goes on after them. */
    private fun rowsOf(text: String): Pair<Int, Boolean> {
        val layouts = mutableListOf<TextLayoutResult>()
        said(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().let { it.lineCount to it.isLineEllipsized(it.lineCount - 1) }
    }

    @Test
    fun leavingIsAskedFirstWithStayingAsTheFirstAnswer() {
        show(inRoom.copy(page = WatchPage.People))
        // Ada's own row says Sen, under the letter that her seat has everywhere else.
        composeRule.onNodeWithText("Sen").assertIsDisplayed()
        composeRule.onNodeWithText("A").assertIsDisplayed()
        focused(TAG_ROOM_LEAVE)
        composeRule.press(Remote.Ok)
        focused(TAG_ROOM_STAY)
        composeRule.press(Remote.Ok)
        assertTrue(harness.done.isEmpty())
        harness.watch = harness.watch.copy(page = WatchPage.Leaving)
        composeRule.waitForIdle()
        composeRule.press(Remote.Down, Remote.Ok)
        assertEquals(listOf("leave"), harness.done)
    }

    @Test
    fun theOwnerInvitesAFriendFromTheRoom() {
        val friends = listOf(Person("u-ada", "Ada"), Person("u-ege", "Ege"))
        show(inRoom.copy(you = room.ownerId, page = WatchPage.People, friends = friends))
        composeRule.onNodeWithTag(inviteTag("u-ada")).assertDoesNotExist()
        focused(inviteTag("u-ege"))
        composeRule.press(Remote.Ok)
        assertEquals(listOf("invite u-ege"), harness.done)
        harness.watch = harness.watch.copy(room = room.copy(invited = listOf(Person("u-ege", "Ege"))))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Davet edildi").assertIsDisplayed()
        focused(TAG_ROOM_LEAVE)
        // Someone else who can be invited appears above the row that has focus.
        harness.watch = harness.watch.copy(friends = friends + Person("u-can", "Can"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(inviteTag("u-can")).assertIsDisplayed()
        focused(TAG_ROOM_LEAVE)
    }

    @Test
    fun whoeverDoesNotOwnTheRoomIsNotOfferedToInvite() {
        show(inRoom.copy(page = WatchPage.People, friends = listOf(Person("u-ege", "Ege"))))
        composeRule.onNodeWithTag(inviteTag("u-ege")).assertDoesNotExist()
        focused(TAG_ROOM_LEAVE)
    }

    @Test
    fun inARoomThePlayerShowsWatchPartysMarkAndTheRoom() {
        show(inRoom.copy(page = null), banner = true)
        composeRule.onNodeWithTag(TAG_WATCH_MARK).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_BANNER_ROOM).assertIsDisplayed()
        composeRule.onNodeWithText("Cuma gecesi · 2 kişi").assertIsDisplayed()
        composeRule.press(Remote.Right)
        assertEquals("in a room one press opens it", WatchPage.Room, harness.watch.page)

        harness.watch = WatchUiState(available = true, loaded = true, notice = WatchNotice.Closed)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_BANNER_ROOM).assertDoesNotExist()
        composeRule.onNodeWithText("Oda kapatıldı").assertIsDisplayed()
        focused(TAG_PLAYER)
    }

    @Test
    fun aNoticeAndAReactionTakeNoFocus() {
        show(
            inRoom.copy(
                page = null,
                notice = WatchNotice.Message("Deniz", "Gördün mü?"),
                reactions = listOf(ShownReaction(1, "u-deniz", "👏")),
            ),
        )
        composeRule.onNodeWithTag(TAG_WATCH_NOTICE).assertIsDisplayed()
        composeRule.onNodeWithText("Gördün mü?").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_WATCH_REACTION).assertExists()
        focused(TAG_PLAYER)
        composeRule.press(Remote.Down)
        assertEquals(listOf(-1), harness.steps)

        harness.watch = harness.watch.copy(notice = WatchNotice.NotTaken("Örnek Haber"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Odanın kanalında değilsin").assertIsDisplayed()
        composeRule.onNodeWithText("Oda şimdi: Örnek Haber · Sağ: oda").assertIsDisplayed()
        focused(TAG_PLAYER)
    }

    @Test
    fun aFailedChannelLeavesTheKeysToTheOpenRoom() {
        harness.app = harness.app.copy(playback = PlaybackState(status = PlaybackStatus.Failed(PlaybackError.STREAM_ENDED, 1)))
        show(inRoom)
        composeRule.onNodeWithTag(TAG_ERROR_PANEL).assertDoesNotExist()
        focused(reactionTag(REACTIONS.first()))
        harness.back()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_ERROR_PANEL).assertIsDisplayed()
    }

    @Test
    fun aMessageIsSaidIntoTheRemoteAndSentOnceItHasBeenRead() {
        show(inRoom.copy(canSpeak = true))
        composeRule.press(Remote.Down)
        focused(TAG_ROOM_SPEAK)
        composeRule.press(Remote.Ok)
        assertEquals(listOf("speak"), harness.done)
        focused(TAG_ROOM_SPOKEN_DONE)

        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.LISTENING, "Bu akşam"))
        composeRule.onNodeWithTag(TAG_ROOM_SPOKEN, useUnmergedTree = true).assertTextEquals("Bu akşam")
        focused(TAG_ROOM_SPOKEN_DONE)
        composeRule.press(Remote.Ok)
        assertEquals("spoken", harness.done.last())

        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.HEARD, "Bu akşam geliyorum"))
        focused(TAG_ROOM_SPOKEN_SEND)
        composeRule.press(Remote.Ok)
        assertEquals("say Bu akşam geliyorum", harness.done.last())
        assertEquals("the channel stays as it is meanwhile", emptyList<Int>(), harness.steps)
    }

    @Test
    fun whatWasMisheardIsSaidAgainOrCorrectedWithTheKeys() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking(), spoken = Spoken(SpokenPhase.HEARD, "Bu aksam")))
        focused(TAG_ROOM_SPOKEN_SEND)
        composeRule.press(Remote.Down)
        focused(TAG_ROOM_SPEAK)
        composeRule.press(Remote.Ok)
        assertEquals(listOf("speak"), harness.done)

        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.HEARD, "Bu aksam"))
        focused(TAG_ROOM_SPOKEN_SEND)
        composeRule.press(Remote.Down, Remote.Down)
        focused(TAG_ROOM_KEYBOARD)
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.Typing("Bu aksam"), harness.watch.page)
        // And the keys lead back to the microphone.
        focused(keyTag("A"))
        composeRule.press(*Array(7) { Remote.Down })
        focused(keyTag("speak"))
        composeRule.press(Remote.Ok)
        assertEquals(listOf("speak", "speak"), harness.done)
    }

    @Test
    fun everyTroubleWithTheMicrophoneIsSaidWholeWithAWayOn() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking()))
        for (problem in DictationProblem.entries) {
            harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.OPENING))
            focused(TAG_ROOM_SPOKEN_DONE)
            harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.FAILED, problem = problem, code = 11))
            focused(TAG_ROOM_SPEAK)
            composeRule.onNodeWithTag(TAG_ROOM_SPOKEN_PROBLEM, useUnmergedTree = true).assertIsDisplayed()
            assertTrue("$problem is cut", !overflows(TAG_ROOM_SPOKEN_PROBLEM))
            composeRule.onNodeWithText("Hata kodu: 11", useUnmergedTree = true).assertIsDisplayed()
            composeRule.press(Remote.Down)
            focused(TAG_ROOM_KEYBOARD)
        }
        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.ASKING))
        focused(TAG_ROOM_SPEAK_CANCEL)
        composeRule.press(Remote.Ok)
        assertNull("the question is not the only way out", harness.watch.page)
    }

    @Test
    fun aLongMessageShowsTheWordsBeingSaidNow() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking(), spoken = Spoken(SpokenPhase.LISTENING, "Başı.")))
        val long = "Başı. " + "uzun bir cümle ".repeat(30) + "sonu."
        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.LISTENING, long))
        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag(TAG_ROOM_SPOKEN, useUnmergedTree = true).fetchSemanticsNode()
        val scroll = node.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("it is longer than the page", scroll.maxValue() > 0f)
        assertEquals("its end is in view", scroll.maxValue(), scroll.value(), 0f)
        focused(TAG_ROOM_SPOKEN_DONE)
    }

    @Test
    fun theWholeMessageIsReadBeforeItIsSent() {
        val sentence = "Çayı koydum, maç başlamadan yetişirsen kapıyı çalma, zile bas; annem de geliyor. "
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking()))
        for (length in listOf(20, 170, 300, 400, MESSAGE_MAX)) {
            val message = sentence.repeat(10).take(length)
            harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.HEARD, message))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(TAG_ROOM_SPOKEN, useUnmergedTree = true).assertTextEquals(message)
            assertTrue("$length characters are cut", !overflows(TAG_ROOM_SPOKEN))
            val shown = composeRule.onNodeWithTag(TAG_ROOM_SPOKEN, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$length characters lie outside the page", layoutOf(TAG_ROOM_SPOKEN).size.height <= shown.height)
            focused(TAG_ROOM_SPOKEN_SEND)
        }
    }

    @Test
    fun okHeldWhileTheMessageComesUpDoesNotSendIt() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking(), spoken = Spoken(SpokenPhase.LISTENING, "Bu akşam")))
        focused(TAG_ROOM_SPOKEN_DONE)
        val remote = composeRule.onRoot()
        // The service ends by itself while the viewer's thumb is on Bitti.
        remote.performKeyInput { keyDown(Remote.Ok.key) }
        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.HEARD, "Bu akşam"))
        focused(TAG_ROOM_SPOKEN_SEND)
        remote.performKeyInput {
            advanceEventTime(1_500)
            keyUp(Remote.Ok.key)
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), harness.done)

        composeRule.press(Remote.Ok)
        assertEquals(listOf("say Bu akşam"), harness.done)
    }

    @Test
    fun okHeldFromOpeningToListeningStillEndsTheMessage() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking(), spoken = Spoken(SpokenPhase.OPENING)))
        val remote = composeRule.onRoot()
        remote.performKeyInput { keyDown(Remote.Ok.key) }
        harness.watch = harness.watch.copy(spoken = Spoken(SpokenPhase.LISTENING, "Bu akşam"))
        composeRule.waitForIdle()
        remote.performKeyInput { keyUp(Remote.Ok.key) }
        composeRule.waitForIdle()
        assertEquals("the row is the same one", listOf("spoken"), harness.done)
    }

    @Test
    fun afterAFailedTryTheKeysStillHoldWhatWasTyped() {
        val failed = Spoken(SpokenPhase.FAILED, problem = DictationProblem.OFFLINE, code = 2)
        show(inRoom.copy(canSpeak = true, page = WatchPage.Speaking(), draft = "Selam", spoken = failed))
        composeRule.press(Remote.Down)
        focused(TAG_ROOM_KEYBOARD)
        composeRule.press(Remote.Ok)
        assertEquals(WatchPage.Typing("Selam"), harness.watch.page)
    }

    @Test
    fun withoutASpeechServiceNothingOfItShows() {
        show(inRoom)
        for (page in listOf(WatchPage.Room, WatchPage.Phrases, WatchPage.Typing())) {
            harness.watch = harness.watch.copy(page = page)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(TAG_ROOM_SPEAK).assertDoesNotExist()
            composeRule.onNodeWithTag(keyTag("speak")).assertDoesNotExist()
        }
    }

    @Test
    fun belowTheReadyPhrasesTheVoiceComesBeforeTheKeys() {
        show(inRoom.copy(canSpeak = true, page = WatchPage.Phrases))
        focused(phraseTag(0))
        composeRule.press(*Array(6) { Remote.Down })
        focused(TAG_ROOM_SPEAK)
        composeRule.press(Remote.Right)
        focused(TAG_ROOM_KEYBOARD)
        composeRule.press(Remote.Left, Remote.Up)
        focused(phraseTag(5))
    }

    private fun layoutOf(tag: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun overflows(tag: String): Boolean = layoutOf(tag).hasVisualOverflow

    @Test
    fun theCodeToShareIsLargeAndClosingItIsTheFirstAnswer() {
        show(WatchUiState(available = true, loaded = true, page = WatchPage.MyCode, friendCode = "ABCD-2345"))
        composeRule.onNodeWithTag(TAG_WATCH_CODE_TEXT).assertTextContains("ABCD-2345")
        focused(TAG_WATCH_YES)
    }

    /** Keeps both states as the view models would, and records what was asked for. */
    private inner class Harness : WatchActions {
        var app by mutableStateOf(
            TvUiState(
                startupComplete = true,
                channels = channels,
                tuned = TunedChannel("id:ch1", 1, "Channel 1", "Group"),
                playingKey = "id:ch1",
                playback = PlaybackState(status = PlaybackStatus.Playing),
                guide = guideOf(lineupOf(channels)),
            ),
        )
        var watch by mutableStateOf(WatchUiState())
        val steps = mutableListOf<Int>()
        val done = mutableListOf<String>()

        val appActions = object : NoOpActions() {
            override fun onChannelStep(delta: Int) {
                steps += delta
            }

            override fun onShowInfo() {
                app = app.copy(bannerVisible = true)
            }

            override fun onOpenChannelList() {
                app = app.copy(overlay = Overlay.CHANNEL_LIST)
            }

            override fun onOpenCategories() {
                app = app.copy(guide = app.guide.copy(categoriesOpen = true))
            }

            override fun onCloseChannelList() {
                app = app.copy(overlay = Overlay.NONE)
            }
        }

        fun back() = onWatchBack()

        override fun onOpenWatch() = onOpenPage(if (watch.inRoom) WatchPage.Room else WatchPage.Home)
        override fun onOpenPage(page: WatchPage) {
            watch = watch.copy(page = page)
        }

        override fun onWatchBack() {
            watch = watch.copy(page = null)
        }

        override fun onCovered() = Unit
        override fun onNoticesShown(shown: Boolean) = Unit
        override fun onReload() = Unit
        override fun onEnterRoom() = onOpenPage(WatchPage.Room)
        override fun onJoin(invite: RoomInvite) {
            done += "join ${invite.roomId}"
        }

        override fun onDecline(invite: RoomInvite) {
            done += "decline ${invite.roomId}"
        }

        override fun onCreateRoom(name: String) {
            done += "create $name"
        }

        override fun onInvite(friend: Person) {
            done += "invite ${friend.userId}"
        }

        override fun onLeaveRoom() {
            done += "leave"
        }

        override fun onReturnToRoom() {
            done += "return"
        }

        override fun onSay(text: String) {
            done += "say $text"
        }

        override fun onSpeak() {
            done += "speak"
            watch = watch.copy(page = WatchPage.Speaking(), spoken = Spoken(SpokenPhase.OPENING))
        }

        override fun onSpoken() {
            done += "spoken"
            watch = watch.copy(spoken = watch.spoken.copy(phase = SpokenPhase.WRITING))
        }

        override fun onReact(emoji: String) {
            done += "react $emoji"
            watch = watch.copy(lastReaction = emoji)
        }

        override fun onAnswerRequest(from: Person, accept: Boolean) {
            done += "answer ${from.userId} $accept"
        }

        override fun onNewCode() {
            done += "code"
        }
    }
}
