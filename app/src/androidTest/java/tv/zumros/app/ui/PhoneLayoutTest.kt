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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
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
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playback.PlaybackState
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.ui.account.SourcesScreen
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
import tv.zumros.app.ui.channels.TAG_CHANNEL_LIST
import tv.zumros.app.ui.channels.TAG_MOVE_DONE
import tv.zumros.app.ui.channels.TAG_MOVE_DOWN
import tv.zumros.app.ui.channels.channelTag
import tv.zumros.app.ui.player.TAG_BANNER
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * The touch layout a phone gets, driven with taps and swipes. These run on the TV emulator
 * with the layout forced, inside a box the size of a phone held upright (411 × 891 dp). At the
 * TV's density that box would not fit its 540 dp height, so it is drawn at one pixel per dp.
 */
@RunWith(AndroidJUnit4::class)
class PhoneLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val channels = (1..30).map { n ->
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
    private val actions = Harness()

    private fun state(overlay: Overlay = Overlay.NONE, guide: ChannelGuide = guide()) = TvUiState(
        startupComplete = true,
        channels = channels,
        tuned = TunedChannel("id:ch3", 3, "Channel 3", "Group"),
        playingKey = "id:ch3",
        playback = PlaybackState(status = PlaybackStatus.Playing),
        overlay = overlay,
        guide = guide,
    )

    private fun guide(editor: ChannelEditor? = null) =
        ChannelGuide(lineup = lineup, categories = lineup.categories(), rows = lineup.view(Category.All), editor = editor)

    private fun showPhone(initial: TvUiState, layout: ScreenLayout = PORTRAIT) {
        actions.state = initial
        composeRule.setContent {
            ZumrosTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    Box(Modifier.requiredSize(PHONE_WIDTH, PHONE_HEIGHT).testTag(SCREEN)) {
                        TvScreen(state = actions.state, actions = actions, onAttachSurface = {}, onDetachSurface = {}, layout = layout)
                    }
                }
            }
        }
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

        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(1, actions.channelListOpened)
        val video = composeRule.onNodeWithTag(TAG_PLAYER).getBoundsInRoot()
        val list = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        assertTrue("list at ${list.top}, video ends at ${video.bottom}", list.top >= video.bottom)
        assertEquals(screen.width.value, list.width.value, 1f)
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

        composeRule.onNodeWithTag(channelTag("id:ch5")).performTouchInput { click() }
        composeRule.onNodeWithTag(channelTag("id:ch4")).performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(listOf("id:ch5"), actions.selected)
        assertEquals(listOf("id:ch4"), actions.optionsOpened)
    }

    @Test
    fun aTapOnTheCategorySelectorOpensTheCategories() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST))

        composeRule.onNodeWithTag(TAG_CATEGORY_SELECTOR).performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(1, actions.categoriesOpened)
    }

    @Test
    fun aMovedChannelHasButtonsInPlaceOfTheArrowKeys() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST, guide = guide(editor = ChannelEditor.Moving("id:ch3"))))

        composeRule.onNodeWithTag(TAG_MOVE_DOWN).performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_MOVE_DONE).performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(listOf(+1), actions.moves)
        assertEquals(1, actions.editorClosed)
    }

    @Test
    fun inLandscapeTheSidebarLeavesMostOfTheVideoAndATapBesideItClosesIt() {
        showPhone(state(overlay = Overlay.CHANNEL_LIST), layout = LANDSCAPE)

        val screen = composeRule.onNodeWithTag(SCREEN).getBoundsInRoot()
        val list = composeRule.onNodeWithTag(TAG_CHANNEL_LIST).getBoundsInRoot()
        assertTrue("sidebar ${list.width} of ${screen.width}", list.width < screen.width / 2)

        composeRule.onNodeWithTag(TAG_PLAYER).performTouchInput { click(centerRight) }
        composeRule.waitForIdle()

        assertEquals(1, actions.backPressed)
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
    fun buttonsAndSourceRowsAnswerTaps() {
        composeRule.setContent {
            ZumrosTheme {
                SourcesScreen(
                    account = AccountInfo("Zümra", "zumra", admin = false),
                    sources = listOf(SourceItem("s1", "News"), SourceItem("s2", "Sports")),
                    activeSourceId = "s1",
                    status = null,
                    deviceCode = null,
                    checking = false,
                    actions = actions,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(sourceTag("s2")).performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_SOURCES_CHECK_AGAIN).performTouchInput { click() }
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CONFIRM).performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals(listOf("s2"), actions.sourcesChosen)
        assertEquals(1, actions.synced)
        assertEquals(1, actions.signedOut)
    }

    /** Opens and closes overlays the way `MainViewModel` does, so the screen recomposes between gestures. */
    private class Harness : NoOpActions() {
        var state by mutableStateOf(TvUiState())
        var channelListOpened = 0
        var categoriesOpened = 0
        var backPressed = 0
        var editorClosed = 0
        var synced = 0
        var signedOut = 0
        var passwordToggles = 0
        var rememberToggles = 0
        var submitted = 0
        val steps = mutableListOf<Int>()
        val selected = mutableListOf<String>()
        val optionsOpened = mutableListOf<String>()
        val moves = mutableListOf<Int>()
        val sourcesChosen = mutableListOf<String>()

        override fun onOpenChannelList() {
            channelListOpened++
            state = state.copy(overlay = Overlay.CHANNEL_LIST)
        }

        override fun onBack() {
            backPressed++
            state = state.copy(overlay = Overlay.NONE)
        }

        override fun onChannelStep(delta: Int) {
            steps += delta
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
        }

        override fun onOpenCategories() {
            categoriesOpened++
        }

        override fun onMoveChannel(delta: Int) {
            moves += delta
        }

        override fun onCloseEditor() {
            editorClosed++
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
        val PHONE_WIDTH = 411.dp
        val PHONE_HEIGHT = 891.dp
        val PORTRAIT = ScreenLayout(touch = true, compact = true)
        val LANDSCAPE = ScreenLayout(touch = true, compact = false)
        const val SCREEN = "phone-screen"
    }
}
