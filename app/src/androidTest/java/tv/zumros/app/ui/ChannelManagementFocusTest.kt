package tv.zumros.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.ui.Remote.Down
import tv.zumros.app.ui.Remote.Left
import tv.zumros.app.ui.Remote.Menu
import tv.zumros.app.ui.Remote.Ok
import tv.zumros.app.ui.Remote.Right
import tv.zumros.app.ui.Remote.Up
import tv.zumros.app.ui.channels.KEY_NUMBER_SAVE
import tv.zumros.app.ui.channels.TAG_BACKUP_ADDRESS
import tv.zumros.app.ui.channels.TAG_BACKUP_ADDRESS_FIELD
import tv.zumros.app.ui.channels.TAG_CHANNEL_EDITOR
import tv.zumros.app.ui.channels.TAG_CHANNEL_INFO
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_EDITOR_CANCEL
import tv.zumros.app.ui.channels.TAG_NUMBER_FIELD
import tv.zumros.app.ui.channels.TAG_NUMBER_HINT
import tv.zumros.app.ui.channels.TAG_OPTION_BACKUPS
import tv.zumros.app.ui.channels.TAG_OPTION_FAVORITE
import tv.zumros.app.ui.channels.TAG_OPTION_HIDE
import tv.zumros.app.ui.channels.TAG_OPTION_INFO
import tv.zumros.app.ui.channels.TAG_OPTION_MOVE
import tv.zumros.app.ui.channels.TAG_OPTION_NUMBER
import tv.zumros.app.ui.channels.TAG_OPTION_RESET
import tv.zumros.app.ui.channels.TAG_RESET_CONFIRM
import tv.zumros.app.ui.channels.TAG_SEARCH_PANEL
import tv.zumros.app.ui.channels.backupTag
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.channels.suggestionTag
import tv.zumros.app.ui.components.keyTag
import kotlin.math.abs

/**
 * What can be done with a channel, with the remote: its dialog over the dimmed picture, the
 * steps its actions open, and moving it through the list. Key events only, on the 1080p canvas.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ChannelManagementFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val lineup = lineupOf(testChannels(20))

    private fun show(
        lineup: Lineup = this.lineup,
        editor: ChannelEditor? = null,
        playingKey: String = "id:ch3",
        keyboard: WindowInsets = WindowInsets(0, 0, 0, 0),
    ): GuideHarness {
        val harness = GuideHarness(lineup, guideOf(lineup, editor = editor))
        composeRule.showChannelBrowser(harness, playingKey, keyboard)
        return harness
    }

    private fun press(vararg keys: Remote) = composeRule.press(*keys)

    private fun back(harness: GuideHarness) = composeRule.back(harness)

    @Test
    fun menuOnAChannelOpensItsDialogInThePanelsPlace() {
        val harness = show()

        press(Menu)

        assertEquals(listOf("id:ch3"), harness.optionsOpened)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()
    }

    /** The target remote has no Menu key: a held OK is how its viewer reaches a channel's actions. */
    @Test
    fun holdingOkOnAChannelOpensItsDialogAndTheRestOfThatPressChoosesNothing() {
        val harness = show()
        val screen = composeRule.onRoot()

        screen.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN))
        screen.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN, repeat = 1))
        composeRule.waitForIdle()
        assertEquals(listOf("id:ch3"), harness.optionsOpened)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        screen.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN, repeat = 2))
        screen.performKeyPress(okEvent(AndroidKeyEvent.ACTION_DOWN, repeat = 3))
        screen.performKeyPress(okEvent(AndroidKeyEvent.ACTION_UP))
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), harness.favoriteToggled)
        assertEquals(emptyList<String>(), harness.selected)

        press(Ok)
        assertEquals(listOf("id:ch3"), harness.favoriteToggled)
    }

    @Test
    fun theDialogStandsInTheMiddleOfTheScreen() {
        show(editor = ChannelEditor.Options("id:ch3"))

        val screen = composeRule.onNodeWithTag(TV_CANVAS).getBoundsInRoot()
        val dialog = composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).getBoundsInRoot()
        val offCentre = abs(((dialog.left + dialog.right) - (screen.left + screen.right)).value / 2)
        val offMiddle = abs(((dialog.top + dialog.bottom) - (screen.top + screen.bottom)).value / 2)
        assertTrue("dialog $dialog on screen $screen", offCentre < 1f && offMiddle < 1f)
    }

    @Test
    fun theActionsTakeFocusAndKeepItAtTheirEdges() {
        val harness = show(editor = ChannelEditor.Options("id:ch3"))
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        press(Up, Left, Right)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        press(Down)
        composeRule.onNodeWithTag(TAG_OPTION_HIDE).assertIsFocused()
        press(Ok)
        assertEquals(listOf("id:ch3"), harness.hiddenToggled)
    }

    @Test
    fun downWalksThroughEveryActionOfAChannelAndStopsAtTheLast() {
        show(editor = ChannelEditor.Options("id:ch3"))

        val order = listOf(TAG_OPTION_HIDE, TAG_OPTION_MOVE, TAG_OPTION_NUMBER, TAG_OPTION_BACKUPS, TAG_OPTION_INFO, TAG_EDITOR_CANCEL)
        for (tag in order) {
            press(Down)
            composeRule.onNodeWithTag(tag).assertIsFocused()
        }
        composeRule.onNodeWithTag(TAG_OPTION_RESET).assertDoesNotExist()

        press(Down)
        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()
    }

    @Test
    fun aLineupWithNumbersOfItsOwnOffersTheWayBackToThePlaylistsOrder() {
        val numbered = lineup.assignNumber("id:ch3", 15)
        val harness = show(lineup = numbered, editor = ChannelEditor.Options("id:ch3"))

        press(Down, Down, Down, Down, Down, Down)
        composeRule.onNodeWithTag(TAG_OPTION_RESET).assertIsFocused()
        press(Ok)

        assertEquals(listOf("id:ch3"), harness.resetRequested)
    }

    @Test
    fun closingTheDialogReturnsFocusToItsChannel() {
        val harness = show()
        press(Down, Down, Menu)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        press(Down, Down, Down, Down, Down, Down)
        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()
        press(Ok)

        assertEquals(1, harness.editorClosed)
        composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()
    }

    @Test
    fun backClosesTheDialogAndReturnsFocusToItsChannel() {
        val harness = show()
        press(Down, Menu)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        back(harness)

        composeRule.onNodeWithTag(channelTag("id:ch4")).assertIsFocused()
    }

    @Test
    fun aChannelHiddenFromItsDialogLeavesFocusAtItsPlaceInTheList() {
        val harness = show()
        press(Down, Down, Menu)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        // What MainViewModel does when Hide is chosen: the channel leaves the rows and the dialog closes.
        composeRule.runOnIdle { harness.guide = guideOf(lineup.setHidden("id:ch5", true)) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(channelTag("id:ch5")).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch6")).assertIsFocused()
    }

    @Test
    fun aSearchResultsDialogReturnsToThatResult() {
        val found = guideOf(lineup).copy(searching = true, query = "1", rows = ChannelSearch().find(lineup, "1"))
        val harness = GuideHarness(lineup, found)
        composeRule.showChannelBrowser(harness, "id:ch3")
        press(Left)
        val result = composeRule.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag)
        assertTrue("$result is a channel", result?.startsWith(channelTag("")) == true)

        press(Menu)
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()
        back(harness)

        composeRule.onNodeWithTag(TAG_SEARCH_PANEL).assertIsDisplayed()
        composeRule.onNodeWithTag(requireNotNull(result)).assertIsFocused()
    }

    @Test
    fun aNewNumberIsTypedOnTheDialogsOwnKeys() {
        val harness = show(editor = ChannelEditor.Numbering("id:ch3"))
        composeRule.onNodeWithTag(keyTag("1")).assertIsFocused()

        press(Ok, Right, Ok)
        assertEquals(listOf("1", "12"), harness.numbersTyped)
        composeRule.onNodeWithTag(TAG_NUMBER_FIELD).assertContentDescriptionEquals("Yazılan numara: 12")

        // Under 2 stand 5, 8 and 0; Delete is at 0's left and Save at its right.
        press(Down, Down, Down)
        composeRule.onNodeWithTag(keyTag("0")).assertIsFocused()
        press(Left, Ok)
        assertEquals(listOf("1", "12", "1"), harness.numbersTyped)

        press(Right, Right)
        composeRule.onNodeWithTag(keyTag(KEY_NUMBER_SAVE)).assertIsFocused()
        press(Ok)
        assertEquals(1, harness.numberSubmitted)
    }

    @Test
    fun aRemoteWithDigitKeysTypesTheNumberToo() {
        val harness = show(editor = ChannelEditor.Numbering("id:ch3"))

        composeRule.pressKeys(listOf(Key.Four, Key.Two, Key.Backspace))

        assertEquals(listOf("4", "42", "4"), harness.numbersTyped)
    }

    @Test
    fun aNumberLongerThanAnyChannelNumberIsNotTyped() {
        val longest = "9".repeat(Lineup.MAX_NUMBER.toString().length)
        val harness = show(editor = ChannelEditor.Numbering("id:ch3", text = longest))

        press(Ok)

        assertEquals(emptyList<String>(), harness.numbersTyped)
    }

    @Test
    fun aNumberThatCannotBeGivenIsExplained() {
        show(editor = ChannelEditor.Numbering("id:ch3", text = "0", invalid = true))

        composeRule.onNodeWithTag(TAG_NUMBER_HINT).assertTextContains("arasında bir numara gir", substring = true)
        composeRule.onNodeWithTag(keyTag("1")).assertIsFocused()
    }

    @Test
    fun returningToThePlaylistsOrderStartsOnCancel() {
        val harness = show(editor = ChannelEditor.ConfirmReset("id:ch3"))
        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()

        press(Right)
        composeRule.onNodeWithTag(TAG_RESET_CONFIRM).assertIsFocused()
        press(Ok)

        assertEquals(1, harness.resetConfirmed)
    }

    @Test
    fun theBackupListStartsOnItsFirstRowAndOkLinksOrRemovesWithoutLeavingIt() {
        val linked = lineup.addBackup("id:ch3", StreamBackup.Entry("id:ch4"))
        val harness = show(lineup = linked, editor = ChannelEditor.Backups("id:ch3", suggestions = listOf("id:ch5")))
        composeRule.onNodeWithTag(backupTag(0)).assertIsFocused()

        press(Down)
        composeRule.onNodeWithTag(suggestionTag("id:ch5")).assertIsFocused()
        press(Ok)
        assertEquals(listOf("id:ch3" to "id:ch5"), harness.linked)

        press(Down)
        composeRule.onNodeWithTag(TAG_BACKUP_ADDRESS).assertIsFocused()
        press(Ok)
        assertEquals(listOf("id:ch3"), harness.addressStarted)

        press(Up, Up, Ok)
        assertEquals(listOf<Pair<String, StreamBackup>>("id:ch3" to StreamBackup.Entry("id:ch4")), harness.removed)
    }

    @Test
    fun theBackupActionOpensTheBackupList() {
        val harness = show(editor = ChannelEditor.Options("id:ch3"))

        press(Down, Down, Down, Down)
        composeRule.onNodeWithTag(TAG_OPTION_BACKUPS).assertIsFocused()
        press(Ok)

        assertEquals(listOf("id:ch3"), harness.backupsOpened)
    }

    @Test
    fun theAddressStepStartsOnItsFieldAndStaysAboveTheKeyboard() {
        show(editor = ChannelEditor.BackupAddress("id:ch3"), keyboard = WindowInsets(bottom = KEYBOARD_HEIGHT))

        composeRule.onNodeWithTag(TAG_BACKUP_ADDRESS_FIELD).assertIsFocused()
        val keyboardTop = composeRule.onNodeWithTag(TV_CANVAS).getBoundsInRoot().bottom - KEYBOARD_HEIGHT
        val dialog = composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).getBoundsInRoot()
        assertTrue("dialog ends at ${dialog.bottom}, keyboard starts at $keyboardTop", dialog.bottom <= keyboardTop)
    }

    @Test
    fun theInfoActionShowsWhatIsKnownOfTheChannelAndNeverItsAddress() {
        val harness = show(editor = ChannelEditor.Options("id:ch3"))

        press(Down, Down, Down, Down, Down)
        composeRule.onNodeWithTag(TAG_OPTION_INFO).assertIsFocused()
        press(Ok)

        assertEquals(listOf("id:ch3"), harness.infoShown)
        composeRule.onNodeWithTag(TAG_CHANNEL_INFO).assertIsDisplayed()
        composeRule.onAllNodes(hasText("example.com", substring = true)).assertCountEquals(0)
        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()

        press(Ok)
        assertEquals(1, harness.editorClosed)
    }

    @Test
    fun theOnlyActionOfTheInfoStepDrawsTheFocusItTakes() {
        show(editor = ChannelEditor.Options("id:ch3"))
        press(Down, Down, Down, Down, Down)
        composeRule.onNodeWithTag(TAG_OPTION_INFO).assertIsFocused()

        press(Ok)

        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()
        assertTrue("Kapat holds focus and draws no focus border", composeRule.drawsFocusBorder(TAG_EDITOR_CANCEL))
    }

    @Test
    fun choosingMoveReturnsToThePanelWithTheChannelMarkedAsMoving() {
        val harness = show()
        press(Down, Down, Menu)

        press(Down, Down)
        composeRule.onNodeWithTag(TAG_OPTION_MOVE).assertIsFocused()
        press(Ok)

        assertEquals(listOf("id:ch5"), harness.moveStarted)
        composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused().assert(isMoving)
    }

    @Test
    fun whileAChannelMovesUpAndDownMoveItAndOkEndsTheMove() {
        val harness = show(editor = ChannelEditor.Moving("id:ch5"))
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()

        press(Down, Up, Up)
        assertEquals(listOf(+1, -1, -1), harness.moves)
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()

        // Left and Right would leave the channel behind; they do nothing until the move ends.
        press(Left, Right)
        assertEquals(0, harness.categoriesOpened)
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()

        press(Ok)
        assertEquals(1, harness.editorClosed)
        assertEquals(emptyList<String>(), harness.selected)
    }

    private companion object {
        val isMoving = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Taşınıyor")

        /** A keyboard over the lower half of the screen, about the size of a TV's. */
        val KEYBOARD_HEIGHT = 270.dp
    }
}
