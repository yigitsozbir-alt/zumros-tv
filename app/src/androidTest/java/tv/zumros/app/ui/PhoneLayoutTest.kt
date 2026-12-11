package tv.zumros.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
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
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.ui.account.TAG_PAIRING_CODE
import tv.zumros.app.ui.account.TAG_SIGN_IN_REMEMBER
import tv.zumros.app.ui.account.TAG_SIGN_IN_SHOW_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_SUBMIT
import tv.zumros.app.ui.account.TAG_SIGN_IN_USERNAME
import tv.zumros.app.ui.account.TAG_SOURCES_CHECK_AGAIN
import tv.zumros.app.ui.account.TAG_SOURCES_SIGN_OUT
import tv.zumros.app.ui.account.TAG_SOURCES_SIGN_OUT_CONFIRM
import tv.zumros.app.ui.account.sourceTag
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.channels.TAG_CATEGORY_SELECTOR
import tv.zumros.app.ui.channels.TAG_CHANNEL_EDITOR
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_MOVE_DONE
import tv.zumros.app.ui.channels.TAG_MOVE_DOWN
import tv.zumros.app.ui.channels.TAG_OPTION_FAVORITE
import tv.zumros.app.ui.channels.TAG_SEARCH
import tv.zumros.app.ui.channels.TAG_SEARCH_FIELD
import tv.zumros.app.ui.channels.TAG_SEARCH_KEYS
import tv.zumros.app.ui.channels.TAG_SETTINGS
import tv.zumros.app.ui.channels.categoryTag
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.player.TAG_BANNER
import tv.zumros.app.ui.player.TAG_ERROR_CHANNEL_LIST
import tv.zumros.app.ui.player.TAG_ERROR_PANEL
import tv.zumros.app.ui.player.TAG_RETRY
import tv.zumros.app.ui.settings.ROW_BUFFER
import tv.zumros.app.ui.settings.settingsRowTag
import tv.zumros.app.ui.settings.settingsSectionTag
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * The touch layout a phone gets, driven with taps and swipes. These run on the TV emulator
 * with the layout forced, inside a box the size of a phone held upright (411 × 891 dp) or
 * turned sideways (891 × 411 dp). At the TV's density the upright box would not fit its 540 dp
 * height, so both are drawn at one pixel per dp.
 */
@RunWith(AndroidJUnit4::class)
class PhoneLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = testChannels(30) { n -> if (n <= 20) "News" else "Sports" }
    private val lineup = lineupOf(channels)
    private val actions = Harness(lineup)

    private fun state(overlay: Overlay = Overlay.NONE, guide: ChannelGuide = guideOf(lineup)) = TvUiState(
        startupComplete = true,
        channels = channels,
        tuned = TunedChannel("id:ch3", 3, "Channel 3", "News"),
        playingKey = "id:ch3",
        playback = PlaybackState(status = PlaybackStatus.Playing),
        overlay = overlay,
        guide = guide,
    )

    private fun showPhone(initial: TvUiState, layout: ScreenLayout = PORTRAIT) {
        actions.state = initial
        val (width, height) = if (layout.compact) SHORT_SIDE to LONG_SIDE else LONG_SIDE to SHORT_SIDE
        composeRule.setContent {
            ZumrosTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    Box(Modifier.requiredSize(width, height).testTag(SCREEN)) {
                        TvScreen(state = actions.state, actions = actions, onAttachSurface = {}, onDetachSurface = {}, layout = layout)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun tap(tag: String) {
        composeRule.onNodeWithTag(tag).performTouchInput { click() }
        composeRule.waitForIdle()
    }

    @Test
    fun uprightVideoSitsOnTopAtSixteenByNine() {
        showPhone(state())

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        assertEquals(screen.top.value, video.top.value, 1f)
        assertEquals(screen.width.value, video.width.value, 1f)
        assertEquals(video.width.value * 9 / 16, video.height.value, 2f)
    }

    @Test
    fun theChannelIsNamedBelowTheVideoWithoutAKeyPress() {
        showPhone(state())

        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val banner = composeRule.onNodeWithTag(TAG_BANNER).assertIsDisplayed().getBoundsInRoot()
        assertTrue("banner at ${banner.top}, video ends at ${video.bottom}", banner.top >= video.bottom)
    }

    @Test
    fun aTapOnTheVideoOpensTheChannelsBelowItAndTheVideoStaysInView() {
        showPhone(state())

        tap(TAG_PLAYER)

        assertEquals(1, actions.channelListOpened)
        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val list = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        assertTrue("list at ${list.top}, video ends at ${video.bottom}", list.top >= video.bottom)
        // The whole width under the video, but for the screen's margins.
        assertEquals(screen.width.value - 2 * PORTRAIT.marginHorizontal.value, list.width.value, 1f)
    }

    @Test
    fun swipesOnTheVideoChangeChannelUpAndDown() {
        showPhone(state())

        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { swipeUp() }
        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { swipeDown() }
        composeRule.waitForIdle()

        assertEquals(listOf(+1, -1), actions.steps)
        assertEquals(0, actions.channelListOpened)
    }

    @Test
    fun aTappedChannelPlaysAndAHeldOneOpensItsOptions() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))

        tap(channelTag("id:ch5"))
        composeRule.onNodeWithTag(channelTag("id:ch4")).performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(listOf("id:ch5"), actions.selected)
        assertEquals(listOf("id:ch4"), actions.optionsOpened)
    }

    @Test
    fun aChannelsDialogOpensBelowTheVideoAndItsActionsAnswerTaps() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))

        composeRule.onNodeWithTag(channelTag("id:ch4")).performTouchInput { longClick() }
        composeRule.waitForIdle()

        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val dialog = composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).assertIsDisplayed().getBoundsInRoot()
        assertTrue("dialog at ${dialog.top}, video ends at ${video.bottom}", dialog.top >= video.bottom)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertDoesNotExist()
        tap(TAG_OPTION_FAVORITE)

        assertEquals(listOf("id:ch4"), actions.favoriteToggled)
    }

    @Test
    fun aTapOnTheCategorySelectorOpensTheCategoriesAndATappedOneIsChosen() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))

        tap(TAG_CATEGORY_SELECTOR)
        assertEquals(1, actions.categoriesOpened)
        composeRule.onNodeWithTag(categoryTag(Category.All)).assertIsDisplayed().assertIsSelected()
        tap(categoryTag(Category.Group("Sports")))

        assertEquals(listOf<Category>(Category.Group("Sports")), actions.categoriesChosen)
        composeRule.onNodeWithTag(channelTag("id:ch21")).assertIsDisplayed()
        composeRule.onNodeWithTag(channelTag("id:ch3")).assertDoesNotExist()
    }

    @Test
    fun searchAndSettingsAnswerTapsAboveTheChannelsAndAboveTheCategories() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))

        tap(TAG_SETTINGS)
        tap(TAG_CATEGORY_SELECTOR)
        tap(TAG_SETTINGS)
        assertEquals(2, actions.settingsOpened)
        tap(TAG_SEARCH)

        assertEquals(1, actions.searchOpened)
        composeRule.onNodeWithTag(TAG_SEARCH_FIELD).assertIsDisplayed()
    }

    @Test
    fun searchIsTypedIntoAFieldWithTheSystemKeyboardAndATappedResultPlays() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))
        tap(TAG_SEARCH)

        // The key grid is the remote's; a finger has the system keyboard.
        composeRule.onNodeWithTag(TAG_SEARCH_KEYS).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_SEARCH_FIELD).performTextInput("channel 2")
        composeRule.waitForIdle()

        assertEquals("channel 2", actions.state.guide.query)
        composeRule.onNodeWithTag(TAG_SEARCH_FIELD).assertTextEquals("channel 2")
        tap(channelTag("id:ch20"))
        assertEquals(listOf("id:ch20"), actions.selected)
    }

    @Test
    fun aMovedChannelHasButtonsInPlaceOfTheArrowKeys() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST, guide = guideOf(lineup, editor = ChannelEditor.Moving("id:ch3"))))

        tap(TAG_MOVE_DOWN)
        tap(TAG_MOVE_DONE)

        assertEquals(listOf(+1), actions.moves)
        assertEquals(1, actions.editorClosed)
    }

    @Test
    fun turnedSidewaysThePanelLeavesMostOfTheVideoAndATapBesideItClosesIt() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST), layout = LANDSCAPE)

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val panel = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        assertEquals("the video fills the screen", screen.width.value, video.width.value, 1f)
        assertTrue("panel $panel of $screen", panel.right - screen.left < screen.width / 2)

        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { click(centerRight) }
        composeRule.waitForIdle()

        assertEquals(1, actions.backPressed)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertDoesNotExist()
    }

    @Test
    fun turnedSidewaysADialogIsCentredAndATapBesideItClosesIt() {
        showPhone(
            state(overlay = Overlay.CHANNEL_LIST, guide = guideOf(lineup, editor = ChannelEditor.Options("id:ch4"))),
            layout = LANDSCAPE,
        )

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val dialog = composeRule.onNodeWithTag(TAG_CHANNEL_EDITOR).assertIsDisplayed().getBoundsInRoot()
        assertEquals("centred", (screen.left.value + screen.right.value) / 2, (dialog.left.value + dialog.right.value) / 2, 1f)
        assertTrue("dialog $dialog inside $screen", dialog.top >= screen.top && dialog.bottom <= screen.bottom)

        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { click(centerRight) }
        composeRule.waitForIdle()

        assertEquals(1, actions.editorClosed)
        // Only the dialog closes: the tap never reaches the video underneath.
        assertEquals(0, actions.backPressed)
        composeRule.onNodeWithTag(TAG_CHANNEL_LIST).assertIsDisplayed()
    }

    @Test
    fun uprightAChannelThatCannotOpenIsExplainedBelowTheVideo() {
        showPhone(state().copy(playback = PlaybackState(status = PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE))))

        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val panel = composeRule.onNodeWithTag(TAG_ERROR_PANEL).assertIsDisplayed().getBoundsInRoot()
        assertTrue("panel at ${panel.top}, video ends at ${video.bottom}", panel.top >= video.bottom)
        tap(TAG_RETRY)
        tap(TAG_ERROR_CHANNEL_LIST)

        assertEquals(1, actions.retried)
        assertEquals(1, actions.channelListOpened)
    }

    @Test
    fun uprightTheSettingsSectionsAreTabsAllInViewAndATapShowsASectionsRows() {
        showPhone(state(overlay = Overlay.SETTINGS))

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        SettingsSection.entries.forEach { section ->
            val tab = composeRule.onNodeWithTag(settingsSectionTag(section)).assertIsDisplayed().getBoundsInRoot()
            assertTrue("$section at $tab, screen $screen", tab.left >= screen.left && tab.right <= screen.right)
        }
        composeRule.onNodeWithTag(settingsSectionTag(SettingsSection.DISPLAY)).assertIsSelected()

        tap(settingsSectionTag(SettingsSection.PLAYBACK))
        composeRule.onNodeWithTag(settingsSectionTag(SettingsSection.PLAYBACK)).assertIsSelected()
        composeRule.onNodeWithTag(settingsSectionTag(SettingsSection.DISPLAY)).assertIsNotSelected()
        tap(settingsRowTag(ROW_BUFFER))

        assertEquals(1, actions.bufferCycles)
    }

    @Test
    fun uprightADecodersLongNameHasALineOfItsOwnInsideTheScreen() {
        val name = "OMX.example.hevc.decoder.awesome2.secure"
        val device = DeviceFacts(
            model = "Test Phone",
            android = "14",
            apiLevel = 34,
            totalRamMb = 4096,
            memoryClassMb = 256,
            lowRam = false,
            display = DisplayFact(width = 1080, height = 2400, refreshRate = 60f),
            densityDpi = 420,
            videoDecoders = listOf(DecoderFact(codec = "video/hevc", name = name, maxWidth = 3840, maxHeight = 2160, hardware = true)),
            appVersion = "1.0",
        )
        showPhone(state(overlay = Overlay.SETTINGS).copy(settings = SettingsUi(section = SettingsSection.DEVICE, device = device)))

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val row = composeRule.onNodeWithTag(settingsRowTag("decoder:$name:video/hevc")).performScrollTo().getBoundsInRoot()
        val format = composeRule.onNodeWithText("H.265", useUnmergedTree = true).getBoundsInRoot()
        val size = composeRule.onNodeWithText("3840×2160", useUnmergedTree = true).getBoundsInRoot()
        val named = composeRule.onNodeWithText(name, useUnmergedTree = true).getBoundsInRoot()

        // The format and the largest picture share the first line; the name has the second to itself.
        assertTrue("format $format, size $size", size.top < format.bottom && size.left >= format.right)
        assertTrue("name $named below format $format", named.top >= format.bottom)
        assertTrue("name $named in row $row on screen $screen", named.left >= row.left && named.right <= row.right && row.right <= screen.right)
        assertTrue("the name on one line: $named against $format", named.height < format.height * 1.5f)
    }

    @Test
    fun uprightTheSignInStacksBrandAndFormAndAnswersTaps() {
        showPhone(
            TvUiState(
                startupComplete = true,
                overlay = Overlay.SIGN_IN,
                signIn = SignInForm(serverEditable = false, username = "zumra", password = "correct horse"),
            ),
        )

        val brand = composeRule.onNodeWithTag(TAG_BRAND_MARK).assertIsDisplayed().getBoundsInRoot()
        val username = composeRule.onNodeWithTag(TAG_SIGN_IN_USERNAME).performScrollTo().assertIsDisplayed().getBoundsInRoot()
        assertTrue("the form sits below the brand", username.top > brand.bottom)
        composeRule.onNodeWithTag(TAG_SIGN_IN_SHOW_PASSWORD).performScrollTo().performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_SIGN_IN_REMEMBER).performScrollTo().performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_SIGN_IN_SUBMIT).performScrollTo().performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(1, actions.passwordToggles)
        assertEquals(1, actions.rememberToggles)
        assertEquals(1, actions.submitted)
    }

    @Test
    fun aPhoneIsPairedInItsOwnWordsWithTheCodeInsideTheScreen() {
        showPhone(
            TvUiState(
                startupComplete = true,
                overlay = Overlay.SIGN_IN,
                pairingOnly = true,
                pairing = PairingStatus.Waiting("7KQ4-MZ2P"),
            ),
        )

        composeRule.onNodeWithText("Bu cihaz hazırlanıyor").assertIsDisplayed()
        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val code = composeRule.onNodeWithTag(TAG_PAIRING_CODE).assertIsDisplayed().assertTextEquals("7KQ4 - MZ2P").getBoundsInRoot()
        assertTrue("code $code inside $screen", code.left >= screen.left && code.right <= screen.right)
    }

    @Test
    fun theAccountsRowsAnswerTapsAndSigningOutAsksFirst() {
        showPhone(
            TvUiState(
                startupComplete = true,
                overlay = Overlay.SOURCES,
                account = AccountInfo("Zümra", "zumra", admin = false),
                sources = listOf(SourceItem("s1", "News"), SourceItem("s2", "Sports")),
                activeSourceId = "s1",
            ),
        )

        tap(sourceTag("s2"))
        composeRule.onNodeWithTag(TAG_SOURCES_CHECK_AGAIN).performScrollTo().performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).performScrollTo().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals("asked first", 0, actions.signedOut)
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CONFIRM).performScrollTo().performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(listOf("s2"), actions.sourcesChosen)
        assertEquals(1, actions.synced)
        assertEquals(1, actions.signedOut)
    }

    /** Keeps the screen's state the way `MainViewModel` does, so it recomposes between gestures. */
    private class Harness(private val lineup: Lineup) : NoOpActions() {
        var state by mutableStateOf(TvUiState())
        private val search = ChannelSearch()
        var channelListOpened = 0
        var categoriesOpened = 0
        var searchOpened = 0
        var settingsOpened = 0
        var backPressed = 0
        var editorClosed = 0
        var retried = 0
        var bufferCycles = 0
        var synced = 0
        var signedOut = 0
        var passwordToggles = 0
        var rememberToggles = 0
        var submitted = 0
        val steps = mutableListOf<Int>()
        val selected = mutableListOf<String>()
        val optionsOpened = mutableListOf<String>()
        val favoriteToggled = mutableListOf<String>()
        val categoriesChosen = mutableListOf<Category>()
        val moves = mutableListOf<Int>()
        val sourcesChosen = mutableListOf<String>()

        private fun guide(change: (ChannelGuide) -> ChannelGuide) {
            state = state.copy(guide = change(state.guide))
        }

        override fun onOpenChannelList() {
            channelListOpened++
            state = state.copy(overlay = Overlay.CHANNEL_LIST, guide = state.guide.closed())
        }

        override fun onBack() {
            backPressed++
            val guide = state.guide
            state = when {
                state.overlay != Overlay.CHANNEL_LIST -> state.copy(overlay = Overlay.NONE)
                guide.editor != null -> state.copy(guide = guide.copy(editor = null))
                guide.categoriesOpen -> state.copy(guide = guide.copy(categoriesOpen = false))
                guide.searching -> state.copy(guide = guideOf(lineup, guide.category))
                else -> state.copy(overlay = Overlay.NONE)
            }
        }

        override fun onChannelStep(delta: Int) {
            steps += delta
        }

        override fun onRetry() {
            retried++
        }

        override fun onTogglePasswordVisible() {
            passwordToggles++
        }

        override fun onToggleRememberSession() {
            rememberToggles++
        }

        override fun onSignInSubmit() {
            submitted++
        }

        override fun onChannelSelected(key: String) {
            selected += key
        }

        override fun onChannelOptions(key: String) {
            optionsOpened += key
            guide { it.copy(editor = ChannelEditor.Options(key)) }
        }

        override fun onToggleFavorite(key: String) {
            favoriteToggled += key
        }

        override fun onOpenCategories() {
            categoriesOpened++
            guide { it.copy(categoriesOpen = true) }
        }

        override fun onCategorySelected(category: Category) {
            categoriesChosen += category
            guide { guideOf(lineup, category) }
        }

        override fun onOpenSearch() {
            searchOpened++
            guide { it.copy(searching = true, query = "", rows = null, editor = null, categoriesOpen = false) }
        }

        override fun onSearchQueryChanged(query: String) {
            guide { it.copy(query = query, rows = search.find(lineup, query)) }
        }

        override fun onOpenSettings() {
            settingsOpened++
        }

        override fun onSettingsSection(section: SettingsSection) {
            state = state.copy(settings = state.settings.copy(section = section))
        }

        override fun onCycleBufferProfile() {
            bufferCycles++
        }

        override fun onMoveChannel(delta: Int) {
            moves += delta
        }

        override fun onCloseEditor() {
            editorClosed++
            guide { it.copy(editor = null) }
        }

        override fun onSourceSelected(id: String) {
            sourcesChosen += id
        }

        override fun onSyncNow() {
            synced++
        }

        override fun onSignOut() {
            signedOut++
        }
    }

    private companion object {
        val SHORT_SIDE = 411.dp
        val LONG_SIDE = 891.dp
        val PORTRAIT = ScreenLayout(touch = true, compact = true)
        val LANDSCAPE = ScreenLayout(touch = true, compact = false)
        const val SCREEN = "phone-screen"
    }
}
