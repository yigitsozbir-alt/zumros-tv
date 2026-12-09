package tv.zumros.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.ui.channels.ChannelListOverlay
import tv.zumros.app.ui.channels.TAG_BACKUP_ADDRESS
import tv.zumros.app.ui.channels.TAG_BACKUP_ADDRESS_FIELD
import tv.zumros.app.ui.channels.TAG_CATEGORY_PANEL
import tv.zumros.app.ui.channels.TAG_CATEGORY_SELECTOR
import tv.zumros.app.ui.channels.TAG_CHANGE_PLAYLIST
import tv.zumros.app.ui.channels.TAG_CHANNEL_EDITOR
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_EDITOR_CANCEL
import tv.zumros.app.ui.channels.TAG_NUMBER_FIELD
import tv.zumros.app.ui.channels.TAG_OPTION_BACKUPS
import tv.zumros.app.ui.channels.TAG_OPTION_FAVORITE
import tv.zumros.app.ui.channels.TAG_OPTION_HIDE
import tv.zumros.app.ui.channels.TAG_REFRESH
import tv.zumros.app.ui.channels.TAG_RESET_CONFIRM
import tv.zumros.app.ui.channels.TAG_SEARCH
import tv.zumros.app.ui.channels.TAG_SEARCH_FIELD
import tv.zumros.app.ui.channels.backupTag
import tv.zumros.app.ui.channels.categoryTag
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.channels.suggestionTag
import tv.zumros.app.ui.importer.ImportScreen
import tv.zumros.app.ui.importer.TAG_IMPORT_LOAD
import tv.zumros.app.ui.importer.TAG_IMPORT_TEST_CHANNELS
import tv.zumros.app.ui.importer.TAG_SOURCE_PLAYLIST
import tv.zumros.app.ui.importer.TAG_SOURCE_XTREAM
import tv.zumros.app.ui.importer.TAG_XTREAM_PASSWORD
import tv.zumros.app.ui.importer.TAG_XTREAM_SIGN_IN
import tv.zumros.app.ui.theme.ZumrosTheme

/** D-pad behaviour of the channel list's categories and editor, and of the source screen; key events only. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ChannelManagementFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = (1..20).map { n ->
        Channel(
            key = "id:ch$n",
            number = n,
            name = "Channel $n",
            group = "Group",
            logoUrl = null,
            streamUrl = "https://live.example.com/$n.m3u8",
            tvgId = "ch$n",
            tvgName = null,
            userAgent = null,
            referrer = null,
            drmProtected = false,
        )
    }
    private val lineup = Lineup.build(Playlist(channels, epgUrls = emptyList(), skippedEntries = 0, truncated = false))
    private val actions = Recorder()

    private fun guide(
        category: Category = Category.All,
        editor: ChannelEditor? = null,
        lineup: Lineup = this.lineup,
        categoriesOpen: Boolean = false,
    ) = ChannelGuide(
        lineup = lineup,
        categories = lineup.categories(),
        category = category,
        rows = lineup.view(category),
        editor = editor,
        categoriesOpen = categoriesOpen,
    )

    private fun showList(guide: ChannelGuide, playingKey: String = "id:ch3") {
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(guide, playingKey, notice = null, canRefresh = true, refreshing = false, actions = actions)
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(tag: String, keys: List<Key>) {
        composeRule.onNodeWithTag(tag).performKeyInput { keys.forEach { pressKey(it) } }
        composeRule.waitForIdle()
    }

    /** The list as MainViewModel shows it: the category panel opens, and a category chosen in it closes it. */
    private fun showManagedList(categoriesOpen: Boolean = false, playingKey: String = "id:ch3"): MutableState<ChannelGuide> {
        val shown = mutableStateOf(guide(categoriesOpen = categoriesOpen))
        actions.categoriesOpenedBy = { shown.value = shown.value.copy(categoriesOpen = true) }
        actions.categorySelectedBy = { category -> shown.value = guide(category = category) }
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(shown.value, playingKey, notice = null, canRefresh = true, refreshing = false, actions = actions)
            }
        }
        composeRule.waitForIdle()
        return shown
    }

    @Test
    fun upFromTheFirstChannelReachesTheCategorySelectorAndOkOpensTheCategoryPanel() {
        showManagedList(playingKey = "id:ch1")

        press(channelTag("id:ch1"), listOf(Key.DirectionUp))
        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
        press(TAG_CATEGORY_SELECTOR, listOf(Key.DirectionCenter))

        assertEquals(1, actions.categoriesOpened)
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertExists()
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()
    }

    @Test
    fun leftFromAnyChannelJumpsToTheCategorySelector() {
        showList(guide(), playingKey = "id:ch12")
        composeRule.onNodeWithTag(channelTag("id:ch12")).assertIsFocused()

        press(channelTag("id:ch12"), listOf(Key.DirectionLeft))

        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
    }

    @Test
    fun rightFromTheCategorySelectorReachesSearch() {
        showList(guide(), playingKey = "id:ch1")

        press(channelTag("id:ch1"), listOf(Key.DirectionUp, Key.DirectionRight))

        composeRule.onNodeWithTag(TAG_SEARCH).assertIsFocused()
    }

    @Test
    fun theCategoryPanelOpensBesideTheSidebarWithoutCoveringIt() {
        showList(guide(categoriesOpen = true))

        val screen = composeRule.onRoot().getBoundsInRoot()
        val sidebar = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        val panel = composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).getBoundsInRoot()
        assertTrue("panel from ${panel.left}, sidebar to ${sidebar.right}", panel.left >= sidebar.right)
        assertTrue("panel to ${panel.right} of ${screen.right}", panel.right <= screen.right)
    }

    @Test
    fun onASmallerScreenTheSidebarAndPanelKeepTheirShares() {
        composeRule.setContent {
            ZumrosTheme {
                Box(Modifier.requiredSize(SMALL_SCREEN_WIDTH, SMALL_SCREEN_HEIGHT).testTag(SMALL_SCREEN)) {
                    ChannelListOverlay(guide(categoriesOpen = true), "id:ch3", null, canRefresh = true, refreshing = false, actions = actions)
                }
            }
        }
        composeRule.waitForIdle()

        val screen = composeRule.onNodeWithTag(SMALL_SCREEN).getBoundsInRoot()
        val sidebar = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        val panel = composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).getBoundsInRoot()
        assertTrue("sidebar ${sidebar.width} of ${screen.width}", sidebar.width <= screen.width * MAX_SIDEBAR_SHARE)
        assertTrue("panel ${panel.left}..${panel.right} in ${screen.left}..${screen.right}", panel.left >= sidebar.right && panel.right <= screen.right)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()
    }

    @Test
    fun theCategoryPanelKeepsFocusAndUpReachesChangePlaylist() {
        showList(guide(categoriesOpen = true))
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()

        press(categoryTag(Category.All), listOf(Key.DirectionLeft))
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()

        press(categoryTag(Category.All), listOf(Key.DirectionUp))
        composeRule.onNode(isFocused()).assert(hasTestTag(TAG_REFRESH) or hasTestTag(TAG_CHANGE_PLAYLIST))
        if (composeRule.onAllNodes(isFocused() and hasTestTag(TAG_REFRESH)).fetchSemanticsNodes().isNotEmpty()) {
            press(TAG_REFRESH, listOf(Key.DirectionRight))
        }
        composeRule.onNodeWithTag(TAG_CHANGE_PLAYLIST).assertIsFocused()
        press(TAG_CHANGE_PLAYLIST, listOf(Key.DirectionCenter))
        assertEquals(1, actions.importOpened)
    }

    @Test
    fun aCategoryChosenInThePanelFocusesItsFirstChannel() {
        showManagedList(categoriesOpen = true)

        press(categoryTag(Category.All), listOf(Key.DirectionDown, Key.DirectionDown))
        composeRule.onNodeWithTag(categoryTag(Category.Group("Group"))).assertIsFocused()
        press(categoryTag(Category.Group("Group")), listOf(Key.DirectionCenter))

        assertEquals(listOf<Category>(Category.Group("Group")), actions.categories)
        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(channelTag("id:ch1")).assertIsFocused()
    }

    @Test
    fun backFromTheCategoryPanelReturnsToTheSelector() {
        val shown = showManagedList()
        press(channelTag("id:ch3"), listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionUp))
        press(TAG_CATEGORY_SELECTOR, listOf(Key.DirectionCenter))
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsFocused()

        // What Back does in MainViewModel while the panel is open.
        shown.value = shown.value.copy(categoriesOpen = false)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(TAG_CATEGORY_PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
    }

    @Test
    fun aLongChannelNameGetsASecondLineInTheNarrowSidebar() {
        // Neither row is the focused one (ch3), whose focus scale would make it taller anyway.
        val named = channels.map { if (it.key == "id:ch4") it.copy(name = "Channel 4 with a long name that needs a second line") else it }
        showList(guide(lineup = Lineup.build(Playlist(named, epgUrls = emptyList(), skippedEntries = 0, truncated = false))))

        val long = composeRule.onNodeWithTag(channelTag("id:ch4")).getBoundsInRoot().height
        val short = composeRule.onNodeWithTag(channelTag("id:ch5")).getBoundsInRoot().height
        assertTrue("long-name row $long, short-name row $short", long > short)
    }

    @Test
    fun noChannelRowReachesUnderAKeyboardThatGivesItsHeight() {
        composeRule.setContent {
            ZumrosTheme {
                Box(Modifier.requiredSize(CANVAS_WIDTH, CANVAS_HEIGHT).testTag(CANVAS)) {
                    ChannelListOverlay(
                        guide(),
                        "id:ch3",
                        notice = null,
                        canRefresh = true,
                        refreshing = false,
                        actions = actions,
                        keyboard = WindowInsets(bottom = KEYBOARD_HEIGHT),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val keyboardTop = with(composeRule.density) {
            composeRule.onNodeWithTag(CANVAS).getBoundsInRoot().bottom.toPx() - KEYBOARD_HEIGHT.toPx()
        }
        val rows = composeRule.onAllNodes(hasTestTagStartingWith(channelTag(""))).fetchSemanticsNodes()
        assertTrue("no channel row shown", rows.isNotEmpty())
        rows.forEach { row ->
            assertTrue("row ends at ${row.boundsInRoot.bottom}, keyboard starts at $keyboardTop", row.boundsInRoot.bottom <= keyboardTop)
        }
    }

    @Test
    fun theSidebarLeavesMostOfTheScreenToTheVideo() {
        showList(guide())

        val screen = composeRule.onRoot().getBoundsInRoot()
        val sidebar = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        assertEquals(screen.left, sidebar.left)
        assertTrue("sidebar ${sidebar.width} of ${screen.width}", sidebar.width <= screen.width * MAX_SIDEBAR_SHARE)
    }

    @Test
    fun theEditorOpensBesideTheSidebarWithoutCoveringIt() {
        showList(guide(editor = ChannelEditor.Options("id:ch3")))

        val screen = composeRule.onRoot().getBoundsInRoot()
        val sidebar = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        val editor = composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).getBoundsInRoot()
        assertTrue("editor from ${editor.left}, sidebar to ${sidebar.right}", editor.left >= sidebar.right)
        assertTrue("editor to ${editor.right} of ${screen.right}", editor.right <= screen.right)
    }

    @Test
    fun menuOnAChannelOpensItsOptions() {
        showList(guide())

        press(channelTag("id:ch3"), listOf(Key.Menu))

        assertEquals(listOf("id:ch3"), actions.optionsOpened)
    }

    @Test
    fun theOptionsTakeFocusAndKeepIt() {
        showList(guide(editor = ChannelEditor.Options("id:ch3")))
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        press(TAG_OPTION_FAVORITE, listOf(Key.DirectionUp, Key.DirectionLeft))
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()

        press(TAG_OPTION_FAVORITE, listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_OPTION_HIDE).assertIsFocused()
        press(TAG_OPTION_HIDE, listOf(Key.DirectionCenter))
        assertEquals(listOf("id:ch3"), actions.hiddenToggled)
    }

    @Test
    fun theReleaseOfTheOkThatOpenedTheOptionsDoesNotChooseOne() {
        var shown by mutableStateOf(guide())
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(shown, "id:ch3", notice = null, canRefresh = true, refreshing = false, actions = actions)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(channelTag("id:ch3")).performKeyInput { keyDown(Key.DirectionCenter) }
        shown = guide(editor = ChannelEditor.Options("id:ch3"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).assertIsFocused()
        composeRule.onNodeWithTag(TAG_OPTION_FAVORITE).performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), actions.favoriteToggled)

        press(TAG_OPTION_FAVORITE, listOf(Key.DirectionCenter))
        assertEquals(listOf("id:ch3"), actions.favoriteToggled)
    }

    @Test
    fun inMoveModeUpAndDownMoveTheChannelAndOkEndsTheMove() {
        showList(guide(editor = ChannelEditor.Moving("id:ch3")))
        composeRule.onNodeWithTag(channelTag("id:ch3")).assertIsFocused()

        press(channelTag("id:ch3"), listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionUp))
        assertEquals(listOf(+1, -1, -1), actions.moves)
        composeRule.onNodeWithTag(channelTag("id:ch3")).assertIsFocused()

        press(channelTag("id:ch3"), listOf(Key.DirectionCenter))
        assertEquals(1, actions.editorClosed)
    }

    @Test
    fun anEmptyCategoryFocusesTheCategorySelector() {
        showList(guide(category = Category.Favorites))
        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()

        press(TAG_CATEGORY_SELECTOR, listOf(Key.DirectionCenter))
        assertEquals(1, actions.categoriesOpened)
    }

    @Test
    fun backFromSearchReturnsToTheChannelFocusedBeforeItAlthoughTheListIsRebuilt() {
        val shown = showSearchableList()
        press(channelTag("id:ch3"), listOf(Key.DirectionDown, Key.DirectionDown))
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()

        openSearchFromTheFocusedChannel()

        // What Back does in MainViewModel: the category's rows again, here from a rebuilt lineup.
        shown.value = guide(lineup = Lineup.build(lineup.playlist))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch5")).assertIsFocused()
    }

    @Test
    fun backFromSearchFallsBackToTheSamePlaceWhenThatChannelHasGone() {
        val shown = showSearchableList()
        press(channelTag("id:ch3"), listOf(Key.DirectionDown, Key.DirectionDown))
        openSearchFromTheFocusedChannel()

        shown.value = guide(lineup = lineup.setHidden("id:ch5", true))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(channelTag("id:ch6")).assertIsFocused()
    }

    /** The list with the playing channel ch3; Search opens as MainViewModel opens it. */
    private fun showSearchableList(): MutableState<ChannelGuide> {
        val shown = mutableStateOf(guide())
        actions.searchOpened = { shown.value = shown.value.copy(searching = true, query = "", rows = null) }
        composeRule.setContent {
            ZumrosTheme {
                ChannelListOverlay(shown.value, "id:ch3", notice = null, canRefresh = true, refreshing = false, actions = actions)
            }
        }
        composeRule.waitForIdle()
        return shown
    }

    /** Left to the category selector, Right to Search, then OK, as on a remote. */
    private fun openSearchFromTheFocusedChannel() {
        composeRule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).assertIsFocused()
        press(TAG_CATEGORY_SELECTOR, listOf(Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_SEARCH).assertIsFocused()
        press(TAG_SEARCH, listOf(Key.DirectionCenter))
        composeRule.onNodeWithTag(TAG_SEARCH_FIELD).assertIsFocused()
    }

    @Test
    fun numberEntryStartsInTheNumberField() {
        showList(guide(editor = ChannelEditor.Numbering("id:ch3")))

        composeRule.onNodeWithTag(TAG_NUMBER_FIELD).assertIsFocused()
    }

    @Test
    fun restoringThePlaylistOrderStartsOnCancel() {
        showList(guide(editor = ChannelEditor.ConfirmReset("id:ch3")))
        composeRule.onNodeWithTag(TAG_EDITOR_CANCEL).assertIsFocused()

        press(TAG_EDITOR_CANCEL, listOf(Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_RESET_CONFIRM).assertIsFocused()
        press(TAG_RESET_CONFIRM, listOf(Key.DirectionCenter))
        assertEquals(1, actions.resetConfirmed)
    }

    private fun showImport(url: String = "", form: SourceForm, xtream: XtreamFields = XtreamFields()) {
        composeRule.setContent {
            ZumrosTheme {
                ImportScreen(
                    url = url,
                    status = ImportStatus.Idle,
                    testModeAvailable = true,
                    form = form,
                    xtream = xtream,
                    onUrlChange = {},
                    onSubmit = {},
                    onUseTestChannels = {},
                    onFormSelected = {},
                    onXtreamServerChange = {},
                    onXtreamUsernameChange = {},
                    onXtreamPasswordChange = {},
                    onXtreamSubmit = { actions.xtreamSubmitted++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun thePlaylistFormKeepsLoadThenTestChannels() {
        showImport(url = "https://example.com/list.m3u", form = SourceForm.PLAYLIST_URL)
        composeRule.onNodeWithTag(TAG_SOURCE_PLAYLIST).assertIsSelected()
        composeRule.onNodeWithTag(TAG_IMPORT_LOAD).assertIsFocused()

        press(TAG_IMPORT_LOAD, listOf(Key.DirectionRight))

        composeRule.onNodeWithTag(TAG_IMPORT_TEST_CHANNELS).assertIsFocused()
    }

    @Test
    fun theXtreamFormStartsOnTheFirstEmptyField() {
        showImport(form = SourceForm.XTREAM, xtream = XtreamFields("http://example.com:8080", "viewer", ""))

        composeRule.onNodeWithTag(TAG_SOURCE_XTREAM).assertIsSelected()
        composeRule.onNodeWithTag(TAG_SOURCE_PLAYLIST).assertIsNotSelected()
        composeRule.onNodeWithTag(TAG_XTREAM_PASSWORD).assertIsFocused()
    }

    @Test
    fun aCompleteXtreamFormStartsOnSignIn() {
        showImport(form = SourceForm.XTREAM, xtream = XtreamFields("http://example.com:8080", "viewer", "secret"))
        composeRule.onNodeWithTag(TAG_XTREAM_SIGN_IN).assertIsFocused()

        press(TAG_XTREAM_SIGN_IN, listOf(Key.DirectionCenter))

        assertEquals(1, actions.xtreamSubmitted)
    }

    @Test
    fun theBackupListStartsOnItsFirstRowAndOkLinksOrRemovesWithoutLeavingIt() {
        val linked = lineup.addBackup("id:ch3", StreamBackup.Entry("id:ch4"))
        showList(guide(editor = ChannelEditor.Backups("id:ch3", suggestions = listOf("id:ch5")), lineup = linked))
        composeRule.onNodeWithTag(backupTag(0)).assertIsFocused()

        press(backupTag(0), listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(suggestionTag("id:ch5")).assertIsFocused()
        press(suggestionTag("id:ch5"), listOf(Key.DirectionCenter))
        assertEquals(listOf("id:ch3" to "id:ch5"), actions.linked)

        press(suggestionTag("id:ch5"), listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_BACKUP_ADDRESS).assertIsFocused()
        press(TAG_BACKUP_ADDRESS, listOf(Key.DirectionCenter))
        assertEquals(listOf("id:ch3"), actions.addressStarted)

        press(TAG_BACKUP_ADDRESS, listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
        assertEquals(listOf("id:ch3" to StreamBackup.Entry("id:ch4")), actions.removed)
    }

    @Test
    fun theBackupOptionOpensTheBackupList() {
        showList(guide(editor = ChannelEditor.Options("id:ch3")))

        press(TAG_OPTION_FAVORITE, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_OPTION_BACKUPS).assertIsFocused()
        press(TAG_OPTION_BACKUPS, listOf(Key.DirectionCenter))

        assertEquals(listOf("id:ch3"), actions.backupsOpened)
    }

    @Test
    fun theAddressStepStartsOnItsField() {
        showList(guide(editor = ChannelEditor.BackupAddress("id:ch3")))

        composeRule.onNodeWithTag(TAG_BACKUP_ADDRESS_FIELD).assertIsFocused()
    }

    private class Recorder : TvActions {
        var importOpened = 0
        val optionsOpened = mutableListOf<String>()
        val favoriteToggled = mutableListOf<String>()
        val hiddenToggled = mutableListOf<String>()
        val moves = mutableListOf<Int>()
        var editorClosed = 0
        val categories = mutableListOf<Category>()
        var categoriesOpened = 0
        var categoriesOpenedBy: () -> Unit = {}
        var categorySelectedBy: (Category) -> Unit = {}
        var resetConfirmed = 0
        var xtreamSubmitted = 0
        val backupsOpened = mutableListOf<String>()
        val linked = mutableListOf<Pair<String, String>>()
        val removed = mutableListOf<Pair<String, StreamBackup>>()
        val addressStarted = mutableListOf<String>()

        override fun onOpenImport() {
            importOpened++
        }

        override fun onChannelOptions(key: String) {
            optionsOpened += key
        }

        override fun onToggleFavorite(key: String) {
            favoriteToggled += key
        }

        override fun onToggleHidden(key: String) {
            hiddenToggled += key
        }

        override fun onMoveChannel(delta: Int) {
            moves += delta
        }

        override fun onCloseEditor() {
            editorClosed++
        }

        override fun onOpenCategories() {
            categoriesOpened++
            categoriesOpenedBy()
        }

        override fun onCategorySelected(category: Category) {
            categories += category
            categorySelectedBy(category)
        }

        override fun onResetNumberingConfirmed() {
            resetConfirmed++
        }

        override fun onXtreamSubmit() {
            xtreamSubmitted++
        }

        override fun onChannelStep(delta: Int) = Unit
        override fun onChannelSelected(key: String) = Unit
        override fun onNextChannel() = Unit
        override fun onRetry() = Unit
        override fun onShowInfo() = Unit
        override fun onOpenChannelList() = Unit
        override fun onBack() = Unit
        override fun onImportUrlChanged(url: String) = Unit
        override fun onImportSubmit() = Unit
        override fun onUseTestChannels() = Unit
        var searchOpened: () -> Unit = {}
        override fun onOpenSearch() = searchOpened()
        override fun onSearchQueryChanged(query: String) = Unit
        override fun onOpenBackups(key: String) {
            backupsOpened += key
        }

        override fun onLinkBackup(key: String, backupKey: String) {
            linked += key to backupKey
        }

        override fun onRemoveBackup(key: String, backup: StreamBackup) {
            removed += key to backup
        }

        override fun onStartBackupAddress(key: String) {
            addressStarted += key
        }

        override fun onBackupAddressChanged(text: String) = Unit
        override fun onBackupAddressSubmit() = Unit
        override fun onStartMove(key: String) = Unit
        override fun onStartNumbering(key: String) = Unit
        override fun onNumberTextChanged(text: String) = Unit
        override fun onNumberSubmit() = Unit
        override fun onResetNumberingRequested(key: String) = Unit
        override fun onRefreshPlaylist() = Unit
        override fun onSourceFormSelected(form: SourceForm) = Unit
        override fun onXtreamServerChanged(text: String) = Unit
        override fun onXtreamUsernameChanged(text: String) = Unit
        override fun onXtreamPasswordChanged(text: String) = Unit
    }
}

/** The single-column sidebar covers about a third of the screen's width; the rest stays video. */
private const val MAX_SIDEBAR_SHARE = 0.35f

/** A 720p panel at 320 dpi: two thirds of the 960 × 540 dp canvas the layout is designed on. */
private val SMALL_SCREEN_WIDTH = 640.dp
private val SMALL_SCREEN_HEIGHT = 360.dp
private const val SMALL_SCREEN = "small-screen"

/** The 1080p canvas, and a keyboard over its lower half, about the size of a TV keyboard. */
private val CANVAS_WIDTH = 960.dp
private val CANVAS_HEIGHT = 540.dp
private val KEYBOARD_HEIGHT = 270.dp
private const val CANVAS = "canvas"

private fun hasTestTagStartingWith(prefix: String) =
    SemanticsMatcher("test tag starting with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }
