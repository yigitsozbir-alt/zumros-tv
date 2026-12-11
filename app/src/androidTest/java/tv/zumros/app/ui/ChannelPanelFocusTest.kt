package tv.zumros.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.ui.Remote.Down
import tv.zumros.app.ui.Remote.Left
import tv.zumros.app.ui.Remote.Ok
import tv.zumros.app.ui.Remote.Right
import tv.zumros.app.ui.Remote.Up
import tv.zumros.app.ui.channels.TAG_CATEGORY_PANEL
import tv.zumros.app.ui.channels.TAG_CATEGORY_SELECTOR
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_SEARCH
import tv.zumros.app.ui.channels.TAG_SEARCH_EMPTY
import tv.zumros.app.ui.channels.TAG_SEARCH_FIELD
import tv.zumros.app.ui.channels.TAG_SEARCH_PANEL
import tv.zumros.app.ui.channels.TAG_SETTINGS
import tv.zumros.app.ui.channels.categoryTag
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.components.keyTag
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * The floating channel panel with the remote: its rows, its header, the categories that take the
 * rows' place and the search that takes the panel's. Key events only, on the 1080p canvas.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ChannelPanelFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = testChannels(40) { n -> if (n <= 20) "News" else "Sports" }
    private val lineup = lineupOf(channels)

    private fun showPanel(
        playingKey: String = "id:ch3",
        lineup: Lineup = this.lineup,
        initial: ChannelGuide = guideOf(lineup),
    ): GuideHarness {
        val harness = GuideHarness(lineup, initial)
        composeRule.showChannelBrowser(harness, playingKey)
        return harness
    }

    /** The search as `MainViewModel` shows it once [query] has been typed. */
    private fun searching(query: String) =
        guideOf(lineup).copy(searching = true, query = query, rows = ChannelSearch().find(lineup, query))

    private fun press(vararg keys: Remote) = composeRule.press(*keys)

    private fun back(harness: GuideHarness) = composeRule.back(harness)

    /** Makes [change] and draws one frame only, so that what this first frame shows can be checked. */
    private fun firstFrameAfter(change: () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle(change)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun letTheScreenSettle() {
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
    }

    private fun focusedTop(): Float = composeRule.onNode(isFocused()).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun thePanelOpensFocusedOnThePlayingChannelWhichStaysMarkedWhenFocusMovesOn() {
        showPanel(playingKey = "id:ch25")
        composeRule.onNodeWithTag(channelTag("id:ch25")).assertIsFocused().assert(isPlaying)

        press(Down)

        composeRule.onNodeWithTag(channelTag("id:ch26")).assertIsFocused().assert(!isPlaying)
        composeRule.onNodeWithTag(channelTag("id:ch25")).assert(isPlaying)
    }

    @Test
    fun okOnAChannelPlaysItByKey() {
        val harness = showPanel(playingKey = "id:ch3")

        press(Down, Ok)

        assertEquals(listOf("id:ch4"), harness.selected)
    }

    @Test
    fun aLongListShowsWholeRowsAndKeepsTheFocusedOneInItsPlace() {
        showPanel(playingKey = "id:ch1")
        assertEquals(ROWS_IN_VIEW, composeRule.wholeRowsInView(channelTag(""), ZumrosDimens.ChannelRowHeight).size)

        val tops = (1..12).map {
            press(Down)
            assertEquals(ROWS_IN_VIEW, composeRule.wholeRowsInView(channelTag(""), ZumrosDimens.ChannelRowHeight).size)
            focusedTop()
        }

        // The third row is the focused row's place: from there on the list moves under it.
        tops.drop(2).forEach { top -> assertEquals(tops[1], top, 1f) }
        composeRule.onNodeWithTag(channelTag("id:ch13")).assertIsFocused()
    }

    @Test
    fun upFromTheFirstChannelReachesTheHeaderWhereRightWalksToSearchAndSettings() {
        val harness = showPanel(playingKey = "id:ch1")

        press(Up)
        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
        press(Right)
        composeRule.onNodeWithTag(TAG_SEARCH).assertIsFocused()
        press(Right)
        composeRule.onNodeWithTag(TAG_SETTINGS).assertIsFocused()
        press(Ok)

        assertEquals(1, harness.settingsOpened)
    }

    @Test
    fun downFromTheHeaderReturnsToTheChannels() {
        showPanel(playingKey = "id:ch1")

        press(Up, Down)

        composeRule.onNodeWithTag(channelTag("id:ch1")).assertIsFocused()
    }

    @Test
    fun leftFromAChannelOpensTheCategoriesInThePanelFocusedOnTheOneShown() {
        val harness = showPanel(playingKey = "id:ch12")

        press(Left)

        assertEquals(1, harness.categoriesOpened)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertIsDisplayed()
        composeRule.onNodeWithTag(channelTag("id:ch12")).assertDoesNotExist()
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused().assertIsSelected()
        composeRule.onNodeWithTag(categoryTag(Category.Group("News"))).assertIsNotSelected()
    }

    @Test
    fun rightFromTheCategoriesReturnsToTheChannelFocusedBefore() {
        val harness = showPanel(playingKey = "id:ch12")
        press(Down, Down, Left)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()

        press(Right)

        assertEquals(1, harness.backPressed)
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch14")).assertIsFocused()
    }

    @Test
    fun backFromTheCategoriesReturnsToTheChannelFocusedBefore() {
        val harness = showPanel(playingKey = "id:ch12")
        press(Down, Left, Down)
        composeRule.onNodeWithTag(categoryTag(Category.Favorites)).assertIsFocused()

        back(harness)

        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch13")).assertIsFocused()
    }

    /**
     * On a slow stick every frame is seen. The first one that shows the channels again shows them
     * around the channel that had focus, never from the top of the list.
     */
    @Test
    fun theChannelsComeBackFromTheCategoriesAlreadyAtTheChannelFocusedBefore() {
        val harness = showPanel(playingKey = "id:ch30")
        press(Left)
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertIsDisplayed()

        firstFrameAfter { harness.onBack() }

        composeRule.onNodeWithTag(channelTag("id:ch30")).assertIsDisplayed()
        composeRule.onNodeWithTag(channelTag("id:ch1")).assertDoesNotExist()
        letTheScreenSettle()
        composeRule.onNodeWithTag(channelTag("id:ch30")).assertIsFocused()
    }

    @Test
    fun okOnTheSelectorOpensTheCategoriesAndBackReturnsToIt() {
        val harness = showPanel(playingKey = "id:ch1")
        press(Up, Ok)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()

        back(harness)

        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
    }

    @Test
    fun aChosenCategoryShowsItsChannelsFocusedOnItsFirstOrOnThePlayingOne() {
        val harness = showPanel(playingKey = "id:ch3")

        press(Left, Down, Down, Down)
        composeRule.onNodeWithTag(categoryTag(Category.Group("Sports"))).assertIsFocused()
        press(Ok)

        assertEquals(listOf<Category>(Category.Group("Sports")), harness.categoriesChosen)
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch21")).assertIsFocused()

        // Among the categories again the one shown has focus; the playing channel's own opens on it.
        press(Left)
        composeRule.onNodeWithTag(categoryTag(Category.Group("Sports"))).assertIsFocused().assertIsSelected()
        press(Up, Ok)

        composeRule.onNodeWithTag(channelTag("id:ch3")).assertIsFocused()
    }

    @Test
    fun theCategoriesKeepFocusAtTheirEdges() {
        showPanel(playingKey = "id:ch3")
        press(Left)

        press(Left)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()
        press(Down, Down, Down, Down)
        composeRule.onNodeWithTag(categoryTag(Category.Group("Sports"))).assertIsFocused()
    }

    @Test
    fun aLongCategoryListShowsWholeRowsAndKeepsTheFocusedOneInItsPlace() {
        val many = lineupOf(testChannels(40) { n -> "Group ${(n + 1) / 2}" })
        showPanel(playingKey = "id:ch1", lineup = many, initial = guideOf(many, categoriesOpen = true))
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()
        assertEquals(CATEGORIES_IN_VIEW, composeRule.wholeRowsInView(CATEGORY_TAGS, ZumrosDimens.CategoryRowHeight).size)

        val tops = (1..14).map {
            press(Down)
            assertEquals(CATEGORIES_IN_VIEW, composeRule.wholeRowsInView(CATEGORY_TAGS, ZumrosDimens.CategoryRowHeight).size)
            focusedTop()
        }

        // The fourth row is the focused category's place.
        tops.drop(3).forEach { top -> assertEquals(tops[2], top, 1f) }
        composeRule.onNodeWithTag(categoryTag(Category.Group("Group 13"))).assertIsFocused()
    }

    /**
     * A long playlist leaves the panel's header hundreds of rows above the playing channel. The
     * categories are one press away and short, and Search and Settings stand right above them.
     */
    @Test
    fun searchAndSettingsStandAboveTheCategoriesHoweverFarDownTheChannelsAre() {
        val harness = showPanel(playingKey = "id:ch35")

        press(Left, Up)
        composeRule.onNodeWithTag(TAG_SEARCH).assertIsFocused()
        press(Right)
        composeRule.onNodeWithTag(TAG_SETTINGS).assertIsFocused()
        press(Down)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()
        press(Up, Right, Ok)

        assertEquals(1, harness.settingsOpened)
    }

    @Test
    fun searchAndSettingsStandInTheSamePlaceAboveTheCategoriesAsAboveTheChannels() {
        showPanel(playingKey = "id:ch3")
        val search = composeRule.onNodeWithTag(TAG_SEARCH).getBoundsInRoot()
        val settings = composeRule.onNodeWithTag(TAG_SETTINGS).getBoundsInRoot()

        press(Left)

        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertIsDisplayed()
        assertEquals(search, composeRule.onNodeWithTag(TAG_SEARCH).getBoundsInRoot())
        assertEquals(settings, composeRule.onNodeWithTag(TAG_SETTINGS).getBoundsInRoot())
    }

    @Test
    fun searchOpenedAboveTheCategoriesReturnsToTheChannelFocusedBeforeThem() {
        val harness = showPanel(playingKey = "id:ch35")
        press(Down, Left, Up, Ok)
        assertEquals(1, harness.searchOpened)
        composeRule.onNodeWithTag(keyTag("A")).assertIsFocused()

        // What Back does in MainViewModel: the category's rows again, here from a rebuilt lineup.
        firstFrameAfter { harness.guide = guideOf(Lineup.build(lineup.playlist)) }

        composeRule.onNodeWithTag(channelTag("id:ch36")).assertIsDisplayed()
        composeRule.onNodeWithTag(channelTag("id:ch1")).assertDoesNotExist()
        letTheScreenSettle()
        composeRule.onNodeWithTag(channelTag("id:ch36")).assertIsFocused()
    }

    @Test
    fun backFromSearchFallsBackToTheSamePlaceWhenThatChannelHasGone() {
        val harness = showPanel(playingKey = "id:ch35")
        press(Down, Left, Up, Ok)
        composeRule.onNodeWithTag(keyTag("A")).assertIsFocused()

        composeRule.runOnIdle { harness.guide = guideOf(lineup.setHidden("id:ch36", true)) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(channelTag("id:ch37")).assertIsFocused()
    }

    @Test
    fun backFromASearchThatWasOpenWhenTheScreenWasRebuiltFocusesThePlayingChannel() {
        val harness = showPanel(playingKey = "id:ch7", initial = searching(""))
        composeRule.onNodeWithTag(keyTag("A")).assertIsFocused()

        back(harness)

        composeRule.onNodeWithTag(channelTag("id:ch7")).assertIsFocused()
    }

    @Test
    fun searchOpensOnItsOwnKeyboardAndAPressedKeyWritesItsSmallLetter() {
        val harness = showPanel(playingKey = "id:ch1")
        press(Up, Right, Ok)

        composeRule.onNodeWithTag(TAG_SEARCH_PANEL).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertDoesNotExist()
        composeRule.onNodeWithTag(keyTag("A")).assertIsFocused()

        press(Right, Right, Ok)

        assertEquals(listOf("c"), harness.queries)
        composeRule.onNodeWithTag(TAG_SEARCH_FIELD).assertContentDescriptionEquals("Aranan: c")
        composeRule.onNodeWithTag(keyTag("C")).assertIsFocused()
    }

    @Test
    fun leftFromTheKeyboardReachesTheResultsAndOkPlaysOne() {
        val harness = showPanel(playingKey = "id:ch1", initial = searching("4"))
        composeRule.onNodeWithTag(keyTag("A")).assertIsFocused()

        press(Left)
        composeRule.onNode(isFocused()).assert(hasTestTagStartingWith(channelTag("")))
        press(Ok)

        val played = harness.selected.single()
        assertTrue("$played is a channel with a 4", played in setOf("id:ch4", "id:ch14", "id:ch24", "id:ch34", "id:ch40"))
    }

    @Test
    fun aSearchWithoutAMatchSaysSoAndKeepsFocusOnTheKeyboard() {
        val harness = showPanel(playingKey = "id:ch1", initial = searching(""))
        composeRule.onNodeWithText("Bir kanal adı ya da numarası yaz.").assertIsDisplayed()

        // Q stands in the fifth row, second from the left; no channel here has one.
        press(Down, Down, Down, Down, Right, Ok)

        assertEquals(listOf("q"), harness.queries)
        composeRule.onNodeWithTag(TAG_SEARCH_EMPTY).assertIsDisplayed()
        composeRule.onNodeWithTag(keyTag("Q")).assertIsFocused()
    }

    @Test
    fun aKeyboardThatIsPluggedInTypesIntoTheSearchToo() {
        val harness = showPanel(playingKey = "id:ch1", initial = searching(""))

        composeRule.pressKeys(listOf(Key.C, Key.Four, Key.Backspace))

        assertEquals(listOf("c", "c4", "c"), harness.queries)
    }

    @Test
    fun anEmptyCategoryFocusesTheSelectorAndSaysWhatToDo() {
        val harness = showPanel(initial = guideOf(lineup, Category.Favorites))

        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
        composeRule.onNodeWithText("Henüz favori yok.", substring = true).assertIsDisplayed()
        press(Ok)

        assertEquals(1, harness.categoriesOpened)
    }

    @Test
    fun theFavoritesShowOnlyFavoriteChannelsEachMarkedAsOne() {
        val starred = lineup.toggleFavorite("id:ch7").toggleFavorite("id:ch22")
        showPanel(playingKey = "id:ch3", lineup = starred, initial = guideOf(starred, Category.Favorites))

        composeRule.onNodeWithTag(channelTag("id:ch7")).assertIsFocused().assert(isFavorite)
        composeRule.onNodeWithTag(channelTag("id:ch22")).assert(isFavorite)
        composeRule.onNodeWithTag(channelTag("id:ch3")).assertDoesNotExist()
    }

    private companion object {
        val isPlaying = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Oynatılıyor")
        val isFavorite = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Favori")

        /** What the TV canvas shows at a time: five channels, or eight categories. */
        const val ROWS_IN_VIEW = 5
        const val CATEGORIES_IN_VIEW = 8

        /** What every category row's tag starts with. */
        const val CATEGORY_TAGS = "category:"
    }
}
