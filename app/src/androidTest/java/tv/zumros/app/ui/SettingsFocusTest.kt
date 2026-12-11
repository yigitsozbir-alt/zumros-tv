package tv.zumros.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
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
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.data.settings.AspectMode
import tv.zumros.app.data.settings.ViewerPrefs
import tv.zumros.app.ui.Remote.Down
import tv.zumros.app.ui.Remote.Left
import tv.zumros.app.ui.Remote.Ok
import tv.zumros.app.ui.Remote.Right
import tv.zumros.app.ui.Remote.Up
import tv.zumros.app.ui.settings.ROW_ASPECT
import tv.zumros.app.ui.settings.ROW_BANNER_TIME
import tv.zumros.app.ui.settings.ROW_BUFFER
import tv.zumros.app.ui.settings.ROW_CLOCK
import tv.zumros.app.ui.settings.ROW_DEVICE_LOADING
import tv.zumros.app.ui.settings.ROW_REFRESH
import tv.zumros.app.ui.settings.ROW_SOURCES
import tv.zumros.app.ui.settings.ROW_VERSION
import tv.zumros.app.ui.settings.SettingsScreen
import tv.zumros.app.ui.settings.TAG_SETTINGS_SECTION_TITLE
import tv.zumros.app.ui.settings.settingsRowTag
import tv.zumros.app.ui.settings.settingsSectionTag
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * The settings screen with the remote: the sections at the left, the rows of the one in focus
 * beside them. Key events only, on the 1080p canvas.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val opened = TvUiState(
        overlay = Overlay.SETTINGS,
        canRefresh = true,
        account = AccountInfo(displayName = "Zümra", username = "zumra", admin = false),
    )

    private fun show(state: TvUiState = opened): SettingsHarness {
        val harness = SettingsHarness(state)
        composeRule.setContent {
            ZumrosTheme {
                Box(Modifier.requiredSize(TV_CANVAS_WIDTH, TV_CANVAS_HEIGHT).testTag(TV_CANVAS)) {
                    SettingsScreen(harness.state, harness)
                }
            }
        }
        composeRule.waitForIdle()
        return harness
    }

    private fun press(vararg keys: Remote) = composeRule.press(*keys)

    private fun section(section: SettingsSection) = composeRule.onNodeWithTag(settingsSectionTag(section))

    private fun row(id: String) = composeRule.onNodeWithTag(settingsRowTag(id))

    private fun sectionTitle() = composeRule.onNodeWithTag(TAG_SETTINGS_SECTION_TITLE)

    @Test
    fun settingsOpenOnTheirFirstSectionAndShowItsRows() {
        show()

        section(SettingsSection.DISPLAY).assertIsFocused().assertIsSelected()
        sectionTitle().assertTextEquals("Görüntü")
        row(ROW_ASPECT).assertIsDisplayed()
        row(ROW_BANNER_TIME).assertIsDisplayed()
        row(ROW_CLOCK).assertIsDisplayed()
    }

    @Test
    fun upAndDownWalkTheSectionsAndTheOneInFocusIsTheOneShown() {
        show()

        press(Down)
        section(SettingsSection.PLAYBACK).assertIsFocused().assertIsSelected()
        section(SettingsSection.DISPLAY).assertIsNotSelected()
        sectionTitle().assertTextEquals("Oynatma")
        row(ROW_BUFFER).assertIsDisplayed()
        row(ROW_ASPECT).assertDoesNotExist()

        press(Down, Down, Down)
        section(SettingsSection.DIAGNOSTICS).assertIsFocused()
        sectionTitle().assertTextEquals("Tanılama")
    }

    @Test
    fun theSectionsKeepFocusAtTheirEdges() {
        show()

        press(Up, Left)
        section(SettingsSection.DISPLAY).assertIsFocused()

        press(Down, Down, Down, Down, Down)
        section(SettingsSection.DIAGNOSTICS).assertIsFocused()
    }

    @Test
    fun rightAndOkMoveIntoTheRowsAndLeftComesBackToTheSection() {
        show()
        press(Down)

        press(Right)
        row(ROW_BUFFER).assertIsFocused()
        // The section shown stays marked while focus is among its rows.
        section(SettingsSection.PLAYBACK).assertIsSelected()

        press(Left)
        section(SettingsSection.PLAYBACK).assertIsFocused()
        press(Ok)
        row(ROW_BUFFER).assertIsFocused()
    }

    @Test
    fun okOnASettingChangesItAndTheRowShowsTheNewChoice() {
        val harness = show()

        press(Right, Ok)
        assertEquals(AspectMode.FILL, harness.state.viewer.aspectMode)
        row(ROW_ASPECT).assertIsFocused()
        composeRule.onNodeWithText("Doldur").assertIsDisplayed()

        press(Down, Ok)
        assertEquals(8, harness.state.viewer.bannerSeconds)
        row(ROW_BANNER_TIME).assertIsFocused()
        composeRule.onNodeWithText("8 saniye").assertIsDisplayed()

        press(Down, Ok)
        assertEquals(true, harness.state.viewer.clockAlways)
        row(ROW_CLOCK).assertIsFocused()
        composeRule.onNodeWithText("Her zaman").assertIsDisplayed()
    }

    @Test
    fun theBufferSettingWalksItsThreeProfiles() {
        val harness = show()
        press(Down, Right)

        press(Ok)
        assertEquals(BufferProfile.STABLE, harness.state.viewer.bufferProfile)
        composeRule.onNodeWithText("Kararlı").assertIsDisplayed()
        press(Ok, Ok)

        assertEquals(BufferProfile.BALANCED, harness.state.viewer.bufferProfile)
        row(ROW_BUFFER).assertIsFocused()
    }

    @Test
    fun theRowsKeepFocusAtTheirEdges() {
        show()
        press(Right)

        press(Up, Right)
        row(ROW_ASPECT).assertIsFocused()

        press(Down, Down, Down)
        row(ROW_CLOCK).assertIsFocused()
    }

    @Test
    fun theAppSectionOpensTheSourcesAndRefreshesTheChannelList() {
        val harness = show()
        press(Down, Down)
        sectionTitle().assertTextEquals("Uygulama")

        press(Right)
        row(ROW_SOURCES).assertIsFocused()
        press(Ok)
        assertEquals(1, harness.sourcesOpened)

        press(Down)
        row(ROW_REFRESH).assertIsFocused()
        press(Ok)
        assertEquals(1, harness.refreshed)

        // The version only informs, but the remote reaches it like any row.
        press(Down)
        row(ROW_VERSION).assertIsFocused()
    }

    @Test
    fun backFromTheSourcesReturnsToTheRowThatOpenedThem() {
        show(opened.copy(settings = SettingsUi(section = SettingsSection.APP, returnedFromSources = true)))

        row(ROW_SOURCES).assertIsFocused()
        section(SettingsSection.APP).assertIsSelected()
    }

    @Test
    fun theBuiltInTestChannelsHaveNothingToRefresh() {
        show(opened.copy(canRefresh = false, settings = SettingsUi(section = SettingsSection.APP)))

        row(ROW_SOURCES).assertIsDisplayed()
        row(ROW_REFRESH).assertDoesNotExist()
    }

    @Test
    fun untilTheDeviceHasBeenReadItsSectionSaysSo() {
        show(opened.copy(settings = SettingsUi(section = SettingsSection.DEVICE)))

        row(ROW_DEVICE_LOADING).assertIsDisplayed()
    }

    @Test
    fun aLongSectionShowsWholeRowsAndKeepsTheFocusedOneInItsPlace() {
        show(opened.copy(settings = SettingsUi(section = SettingsSection.DEVICE, device = deviceWith(decoders = 12))))
        press(Right)
        row("model").assertIsFocused()
        val rowsInView = composeRule.wholeRowsInView(ROW_TAGS, ZumrosDimens.SettingsRowHeight).size

        val tops = (1..16).map {
            press(Down)
            // A heading over the decoders is a row without a tag: while one is in view, one row fewer is counted.
            val shown = composeRule.wholeRowsInView(ROW_TAGS, ZumrosDimens.SettingsRowHeight).size
            assertEquals("rows in view after $it presses", true, shown == rowsInView || shown == rowsInView - 1)
            composeRule.onNode(isFocused()).fetchSemanticsNode().boundsInRoot.top
        }

        // The third row is the focused row's place, until the list's end is in view.
        tops.subList(2, 12).forEach { top -> assertEquals(tops[1], top, 1f) }
    }

    @Test
    fun aDecoderWithALongNameStaysOnOneLineSoTheListKeepsWholeRows() {
        val decoders = (1..8).map { n ->
            DecoderFact(
                codec = "video/hevc",
                name = "OMX.example.hevc.decoder.awesome$n.secure.tunneled.lowlatency",
                maxWidth = 3840,
                maxHeight = 2160,
                hardware = true,
            )
        }
        show(opened.copy(settings = SettingsUi(section = SettingsSection.DEVICE, device = deviceWith(decoders = 0).copy(videoDecoders = decoders))))
        press(Right)
        val rowHeight = with(composeRule.density) { ZumrosDimens.SettingsRowHeight.roundToPx() }

        repeat(14) {
            press(Down)
            composeRule.wholeRowsInView(ROW_TAGS, ZumrosDimens.SettingsRowHeight).forEach { row ->
                assertEquals("the height of ${row.config.getOrNull(SemanticsProperties.TestTag)}", rowHeight, row.size.height)
            }
        }

        row("decoder:OMX.example.hevc.decoder.awesome8.secure.tunneled.lowlatency:video/hevc").assertIsFocused()
    }

    @Test
    fun theDecodersAreListedUnderTheDevicesOwnHardwareAndUnderSoftware() {
        val decoders = listOf(
            DecoderFact(codec = "video/avc", name = "c2.test.hw", maxWidth = 1920, maxHeight = 1088, hardware = true),
            DecoderFact(codec = "video/avc", name = "c2.test.sw", maxWidth = 4080, maxHeight = 4080, hardware = false),
        )
        show(opened.copy(settings = SettingsUi(section = SettingsSection.DEVICE, device = deviceWith(decoders = 0).copy(videoDecoders = decoders))))

        val hardware = composeRule.onNodeWithText("Donanım video çözücüleri").fetchSemanticsNode().positionInRoot.y
        val software = composeRule.onNodeWithText("Yazılım video çözücüleri").fetchSemanticsNode().positionInRoot.y
        // Which of the two a decoder is, its heading says: the row keeps its name and its largest picture.
        val hardwareRow = row("decoder:c2.test.hw:video/avc").assertTextEquals("H.264", "c2.test.hw", "1920×1088")
            .fetchSemanticsNode().positionInRoot.y
        val softwareRow = row("decoder:c2.test.sw:video/avc").assertTextEquals("H.264", "c2.test.sw", "4080×4080")
            .fetchSemanticsNode().positionInRoot.y
        assertTrue("$hardware < $hardwareRow < $software < $softwareRow", hardware < hardwareRow && hardwareRow < software && software < softwareRow)
        composeRule.onNodeWithText("Video çözücüler").assertDoesNotExist()
    }

    @Test
    fun whereTheDeviceDoesNotSayWhichTheDecodersShareOneHeading() {
        val decoders = listOf(DecoderFact(codec = "video/avc", name = "c2.test.any", maxWidth = 1920, maxHeight = 1088, hardware = null))
        show(opened.copy(settings = SettingsUi(section = SettingsSection.DEVICE, device = deviceWith(decoders = 0).copy(videoDecoders = decoders))))

        composeRule.onNodeWithText("Video çözücüler").assertExists()
        composeRule.onNodeWithText("Donanım video çözücüleri").assertDoesNotExist()
        composeRule.onNodeWithText("Yazılım video çözücüleri").assertDoesNotExist()
        row("decoder:c2.test.any:video/avc").assertTextEquals("H.264", "c2.test.any", "1920×1088")
    }

    private fun deviceWith(decoders: Int) = DeviceFacts(
        model = "Test Stick",
        android = "14",
        apiLevel = 34,
        totalRamMb = 1024,
        memoryClassMb = 192,
        lowRam = true,
        display = DisplayFact(width = 1920, height = 1080, refreshRate = 60f),
        densityDpi = 320,
        videoDecoders = (1..decoders).map { n ->
            DecoderFact(codec = "video/avc", name = "c2.test.dec$n", maxWidth = 1920, maxHeight = 1080, hardware = n % 2 == 0)
        },
        appVersion = "1.0",
    )

    /** Keeps the screen's state as `MainViewModel` does, so a changed setting shows at once. */
    private class SettingsHarness(initial: TvUiState) : NoOpActions() {
        var state by mutableStateOf(initial)
        var sourcesOpened = 0
        var refreshed = 0

        override fun onSettingsSection(section: SettingsSection) {
            state = state.copy(settings = state.settings.copy(section = section))
        }

        override fun onCycleAspectMode() = change { it.copy(aspectMode = AspectMode.entries.after(it.aspectMode)) }

        override fun onCycleBannerSeconds() = change { it.copy(bannerSeconds = ViewerPrefs.BANNER_SECONDS.after(it.bannerSeconds)) }

        override fun onToggleClockAlways() = change { it.copy(clockAlways = !it.clockAlways) }

        override fun onCycleBufferProfile() = change { it.copy(bufferProfile = BufferProfile.entries.after(it.bufferProfile)) }

        override fun onOpenSources() {
            sourcesOpened++
        }

        override fun onRefreshPlaylist() {
            refreshed++
        }

        private fun change(change: (ViewerPrefs) -> ViewerPrefs) {
            state = state.copy(viewer = change(state.viewer))
        }

        /** The next choice, and the first again after the last. */
        private fun <T> List<T>.after(choice: T): T = this[(indexOf(choice) + 1) % size]
    }

    private companion object {
        /** What every row's tag starts with. */
        const val ROW_TAGS = "settings-row:"
    }
}
