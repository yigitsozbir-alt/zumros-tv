package tv.zumros.app.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateProblem
import tv.zumros.app.core.update.UpdateState
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.TAG_BUTTON_LOADING
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosTheme
import tv.zumros.app.ui.update.TAG_UPDATE
import tv.zumros.app.ui.update.TAG_UPDATE_AMOUNT
import tv.zumros.app.ui.update.TAG_UPDATE_BUTTON
import tv.zumros.app.ui.update.TAG_UPDATE_CONTINUE
import tv.zumros.app.ui.update.TAG_UPDATE_ERROR
import tv.zumros.app.ui.update.TAG_UPDATE_PERCENT
import tv.zumros.app.ui.update.TAG_UPDATE_POSTPONE
import tv.zumros.app.ui.update.TAG_UPDATE_PROGRESS
import tv.zumros.app.ui.update.TAG_UPDATE_TITLE
import tv.zumros.app.ui.update.TAG_UPDATE_VERSIONS
import tv.zumros.app.ui.update.UpdateActions
import tv.zumros.app.ui.update.UpdateGate
import tv.zumros.app.ui.update.UpdateScreen

/** The mandatory update as a TV remote drives it, and the app it keeps closed behind it. */
@RunWith(AndroidJUnit4::class)
class UpdateScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val offer = UpdateOffer(
        tag = "v0.2.0",
        versionCode = 2,
        versionName = "0.2.0",
        sha256 = "ab".repeat(32),
        certificateSha256 = "cd".repeat(32),
        apkUrl = "https://github.com/example-owner/example-app/releases/download/v0.2.0/app-release.apk",
    )
    private val actions = Recorder()

    private class Recorder : UpdateActions {
        var updates = 0
        var continues = 0

        override fun onUpdate() {
            updates++
        }

        override fun onContinue() {
            continues++
        }
    }

    private fun show(state: UpdateState.Blocking) {
        composeRule.setContent { ZumrosTheme { UpdateScreen(state = state, installedVersion = "0.1.0", actions = actions) } }
        composeRule.waitForIdle()
    }

    private fun press(vararg keys: Remote) = composeRule.press(*keys)

    // --- The screen ---

    @Test
    fun anUpdateOnOfferStartsOnTheLargeUpdateButton() {
        show(UpdateState.Offered(offer))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Yeni sürüm hazır")
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("GÜNCELLE"))
        val bounds = composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).getUnclippedBoundsInRoot()
        assertTrue("the button is ${bounds.height} high", bounds.height >= ZumrosDimens.ButtonLargeMinHeight)
        assertTrue("the button is ${bounds.width} wide", bounds.width >= ZumrosDimens.ButtonLargeMinWidth)

        press(Remote.Ok)
        assertEquals(1, actions.updates)
    }

    @Test
    fun theInstalledAndTheNewVersionAreNamed() {
        show(UpdateState.Offered(offer))

        composeRule.onNodeWithTag(TAG_UPDATE_VERSIONS).assertTextEquals("Yüklü sürüm 0.1.0 · Yeni sürüm 0.2.0")
    }

    @Test
    fun aDownloadShowsItsPercentBarAndAmountWhileTheButtonKeepsFocusAndWaits() {
        show(UpdateState.Downloading(offer, received = 2_000_000, total = 4_000_000))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme indiriliyor")
        composeRule.onNodeWithTag(TAG_UPDATE_PERCENT).assertTextEquals("%50")
        composeRule.onNodeWithTag(TAG_UPDATE_AMOUNT).assertTextEquals("1,9 MB / 3,8 MB")
        composeRule.onNodeWithTag(TAG_UPDATE_PROGRESS).assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..1f))
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
        composeRule.onNodeWithTag(TAG_BUTTON_LOADING, useUnmergedTree = true).assertExists()

        press(Remote.Ok)
        assertEquals(0, actions.updates)
    }

    @Test
    fun aDownloadOfUnknownSizeShowsHowMuchHasArrived() {
        show(UpdateState.Downloading(offer, received = 2_000_000, total = null))

        composeRule.onNodeWithTag(TAG_UPDATE_AMOUNT).assertTextEquals("1,9 MB indirildi")
        composeRule.onNodeWithTag(TAG_UPDATE_PERCENT).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_UPDATE_PROGRESS).assertDoesNotExist()
    }

    @Test
    fun eachStepSaysWhatItWaitsForAndTheButtonKeepsFocusThroughThem() {
        var state by mutableStateOf<UpdateState.Blocking>(UpdateState.Verifying(offer))
        composeRule.setContent { ZumrosTheme { UpdateScreen(state = state, installedVersion = "0.1.0", actions = actions) } }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme doğrulanıyor")

        state = UpdateState.AwaitingPermission(offer)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Kurulum izni gerekiyor")

        state = UpdateState.Installing(offer)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Kurulumu onayla")
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertDoesNotExist()

        state = UpdateState.Failed(offer, UpdateProblem.NOT_INSTALLED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("TEKRAR DENE"))
    }

    @Test
    fun aFailedDownloadStaysOnTheScreenWithTryAgainFocused() {
        show(UpdateState.Failed(offer, UpdateProblem.DOWNLOAD))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme indirilemedi")
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("TEKRAR DENE"))
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertDoesNotExist()

        press(Remote.Ok)
        assertEquals(1, actions.updates)
    }

    @Test
    fun aPackageThatFailedItsChecksSaysNothingWasInstalled() {
        show(UpdateState.Failed(offer, UpdateProblem.VERIFICATION))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme doğrulanamadı")
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertTextContains("hiçbir şey yüklenmedi", substring = true)
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR)
            .assertTextContains("geçerli bir güncelleme yoksa uygulama açılır", substring = true)
    }

    @Test
    fun tryAgainFirstAsksTheReleaseAgainWhileTheButtonKeepsFocusAndWaits() {
        show(UpdateState.Checking(offer))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme denetleniyor")
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("Denetleniyor"))
        composeRule.onNodeWithTag(TAG_BUTTON_LOADING, useUnmergedTree = true).assertExists()

        press(Remote.Ok)
        assertEquals(0, actions.updates)
    }

    @Test
    fun aReleaseThatCouldNotBeAskedSaysSoAndOffersTryAgain() {
        show(UpdateState.Failed(offer, UpdateProblem.CHECK))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Sürüm bilgisi alınamadı")
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertTextContains("Güncelleme sunucusuna ulaşılamadı", substring = true)
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("TEKRAR DENE"))
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertDoesNotExist()

        press(Remote.Ok)
        assertEquals(1, actions.updates)
    }

    @Test
    fun aCancelledInstallationSaysTheAppAndItsDataStayAsTheyWere() {
        show(UpdateState.Failed(offer, UpdateProblem.NOT_INSTALLED))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Kurulum tamamlanmadı")
        composeRule.onNodeWithTag(TAG_UPDATE_ERROR).assertTextContains("bilgilerin olduğu gibi duruyor", substring = true)
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_UPDATE_POSTPONE).assertDoesNotExist()
    }

    @Test
    fun theSameFailureAgainOffersToPutTheUpdateOffBesideTryAgainAndSaysForHowLong() {
        show(UpdateState.Failed(offer, UpdateProblem.NOT_INSTALLED, attempts = 2))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Kurulum tamamlanmadı")
        composeRule.onNodeWithTag(TAG_UPDATE_POSTPONE)
            .assertIsDisplayed()
            .assertTextContains("hiçbir şey yüklenmez", substring = true)
            .assertTextContains("6 saat sonra ya da uygulama yeniden açıldığında", substring = true)
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused().assert(hasText("TEKRAR DENE"))
        press(Remote.Right)
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertIsFocused().assert(hasText("Şimdilik devam et"))
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertIsDisplayed()

        press(Remote.Ok)
        assertEquals(1, actions.continues)
        assertEquals(0, actions.updates)
    }

    @Test
    fun aPackageThatFailedItsChecksAgainOffersNoWayPastItButTryAgain() {
        show(UpdateState.Failed(offer, UpdateProblem.VERIFICATION, attempts = 2))

        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_UPDATE_POSTPONE).assertDoesNotExist()
        press(Remote.Right)
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
    }

    @Test
    fun withoutThePermissionTryAgainOpensTheSettingAgain() {
        show(UpdateState.Failed(offer, UpdateProblem.PERMISSION))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Kurulum izni verilmedi")
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertDoesNotExist()
        press(Remote.Ok)
        assertEquals(1, actions.updates)
    }

    @Test
    fun aDeviceThatCannotInstallOffersToGoOnBesideTryAgain() {
        show(UpdateState.Failed(offer, UpdateProblem.INSTALL_UNAVAILABLE))

        composeRule.onNodeWithTag(TAG_UPDATE_TITLE).assertTextEquals("Güncelleme bu cihazda kurulamıyor")
        // Its own text says the update is asked again when the app opens anew.
        composeRule.onNodeWithTag(TAG_UPDATE_POSTPONE).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
        press(Remote.Right)
        composeRule.onNodeWithTag(TAG_UPDATE_CONTINUE).assertIsFocused().assert(hasText("Şimdilik devam et"))

        press(Remote.Ok)
        assertEquals(1, actions.continues)
        assertEquals(0, actions.updates)
    }

    // --- The app behind it ---

    /** The app below: one element that takes focus as the app starts, and the keys it was given. */
    @Composable
    private fun App(focus: FocusRequester, keys: MutableList<Key>) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
            FocusCard(
                onClick = {},
                modifier = Modifier
                    .size(ZumrosDimens.ButtonMinWidth, ZumrosDimens.ButtonMinHeight)
                    .focusRequester(focus)
                    .testTag(APP)
                    // Before the element's own handling, which takes OK as a click.
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) keys += event.key
                        false
                    },
            ) {}
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    private fun showGate(update: () -> UpdateState, appFocus: FocusRequester, keys: MutableList<Key>) {
        composeRule.setContent {
            ZumrosTheme {
                UpdateGate(update = update(), installedVersion = "0.1.0", actions = actions, onLeave = {}) {
                    App(appFocus, keys)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun withoutAnUpdateTheAppIsAsItWas() {
        val keys = mutableListOf<Key>()
        showGate({ UpdateState.Clear }, FocusRequester(), keys)

        composeRule.onNodeWithTag(TAG_UPDATE).assertDoesNotExist()
        composeRule.onNodeWithTag(APP).assertIsFocused()
        press(Remote.Ok)
        assertEquals(listOf(Key.DirectionCenter), keys)
    }

    @Test
    fun whileAnUpdateBlocksItTheAppGetsNoFocusNoKeysAndIsNotRead() {
        val keys = mutableListOf<Key>()
        val appFocus = FocusRequester()
        showGate({ UpdateState.Offered(offer) }, appFocus, keys)

        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
        // Hidden from screen readers, and so from the semantics tree.
        composeRule.onNodeWithTag(APP).assertDoesNotExist()

        press(Remote.Up, Remote.Left, Remote.Down, Remote.Right)
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()

        // The app asking for focus behind the update, as the player does when a channel starts.
        composeRule.runOnIdle { appFocus.requestFocus() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()
        assertTrue("the app got keys behind the update: $keys", keys.isEmpty())
    }

    @Test
    fun whenTheUpdateLetsTheAppGoFocusReturnsToWhereItWas() {
        val keys = mutableListOf<Key>()
        var update by mutableStateOf<UpdateState>(UpdateState.Failed(offer, UpdateProblem.INSTALL_UNAVAILABLE))
        showGate({ update }, FocusRequester(), keys)
        composeRule.onNodeWithTag(TAG_UPDATE_BUTTON).assertIsFocused()

        update = UpdateState.Clear
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(TAG_UPDATE).assertDoesNotExist()
        composeRule.onNodeWithTag(APP).assertIsFocused()
        press(Remote.Ok)
        assertEquals(listOf(Key.DirectionCenter), keys)
    }

    @Test
    fun backOnTheUpdateLeavesTheAppEvenWhereTheAppBelowTakesBack() {
        var update by mutableStateOf<UpdateState>(UpdateState.Clear)
        var left = 0
        var appBacks = 0
        val appFocus = FocusRequester()
        val keys = mutableListOf<Key>()
        lateinit var dispatcher: OnBackPressedDispatcher
        composeRule.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            ZumrosTheme {
                UpdateGate(update = update, installedVersion = "0.1.0", actions = actions, onLeave = { left++ }) {
                    // Taken before the update arrives, as a dialog open in the app would have.
                    BackHandler { appBacks++ }
                    App(appFocus, keys)
                }
            }
        }
        composeRule.waitForIdle()

        update = UpdateState.Offered(offer)
        composeRule.waitForIdle()
        composeRule.runOnIdle { dispatcher.onBackPressed() }
        assertEquals(1, left)
        assertEquals(0, appBacks)

        update = UpdateState.Clear
        composeRule.waitForIdle()
        composeRule.runOnIdle { dispatcher.onBackPressed() }
        assertEquals(1, left)
        assertEquals(1, appBacks)
    }

    private companion object {
        const val APP = "app-below"
    }
}
