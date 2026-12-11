package tv.zumros.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.core.account.SignInError
import tv.zumros.app.ui.account.SignInScreen
import tv.zumros.app.ui.account.TAG_PAIRING
import tv.zumros.app.ui.account.TAG_PAIRING_CODE
import tv.zumros.app.ui.account.TAG_PAIRING_ERROR
import tv.zumros.app.ui.account.TAG_PAIRING_NEW_CODE
import tv.zumros.app.ui.account.SourcesScreen
import tv.zumros.app.ui.account.TAG_CONNECTION
import tv.zumros.app.ui.account.TAG_CONNECTION_RETRY
import tv.zumros.app.ui.account.TAG_SIGN_IN
import tv.zumros.app.ui.account.TAG_SIGN_IN_CODE
import tv.zumros.app.ui.account.TAG_SIGN_IN_ERROR
import tv.zumros.app.ui.account.TAG_SIGN_IN_MODE_CODE
import tv.zumros.app.ui.account.TAG_SIGN_IN_MODE_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_REMEMBER
import tv.zumros.app.ui.account.TAG_SIGN_IN_SERVER
import tv.zumros.app.ui.account.TAG_SIGN_IN_SHOW_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_SIGNED_OUT
import tv.zumros.app.ui.account.TAG_SIGN_IN_SUBMIT
import tv.zumros.app.ui.account.TAG_SIGN_IN_USERNAME
import tv.zumros.app.ui.account.TAG_SOURCES_CHECK_AGAIN
import tv.zumros.app.ui.account.TAG_SOURCES_DEVICE_CODE
import tv.zumros.app.ui.account.TAG_SOURCES_DEVICE_CODE_VALUE
import tv.zumros.app.ui.account.TAG_SOURCES_SIGN_OUT
import tv.zumros.app.ui.account.TAG_SOURCES_SIGN_OUT_CANCEL
import tv.zumros.app.ui.account.TAG_SOURCES_SIGN_OUT_CONFIRM
import tv.zumros.app.ui.account.TAG_SOURCES_STATUS
import tv.zumros.app.ui.account.sourceTag
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.components.TAG_BUTTON_LOADING
import tv.zumros.app.ui.theme.ZumrosTheme

/** D-pad behaviour of the sign-in and sources screens, as a TV remote drives them. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AccountScreensFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val actions = Recorder()
    private val account = AccountInfo(displayName = "Zümra", username = "zumra", admin = false)
    private val sources = listOf(SourceItem("s1", "News"), SourceItem("s2", "Sports"), SourceItem("s3", "Music"))

    private fun showSignIn(form: SignInForm) {
        composeRule.setContent { ZumrosTheme { SignInScreen(form = form, testModeAvailable = true, actions = actions) } }
        composeRule.waitForIdle()
    }

    private fun showSources(
        sources: List<SourceItem> = this.sources,
        active: String? = "s2",
        status: SourceStatus? = null,
        deviceCode: DeviceCode? = null,
    ) {
        composeRule.setContent {
            ZumrosTheme {
                SourcesScreen(
                    account = account,
                    sources = sources,
                    activeSourceId = active,
                    status = status,
                    deviceCode = deviceCode,
                    checking = false,
                    actions = actions,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(tag: String, keys: List<Key>) {
        composeRule.onNodeWithTag(tag).performKeyInput { keys.forEach { pressKey(it) } }
        composeRule.waitForIdle()
    }

    @Test
    fun aBuiltInServerStartsOnTheUsername() {
        showSignIn(SignInForm(serverEditable = false))

        composeRule.onNodeWithTag(TAG_SIGN_IN_USERNAME).assertIsFocused()
        assertEquals(0, composeRule.onAllNodes(hasTestTag(TAG_SIGN_IN_SERVER)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(TAG_SIGN_IN_MODE_PASSWORD).assertIsSelected()
        composeRule.onNodeWithTag(TAG_SIGN_IN_MODE_CODE).assertIsNotSelected()
    }

    @Test
    fun anEmptyServerFieldComesFirst() {
        showSignIn(SignInForm(serverEditable = true))

        composeRule.onNodeWithTag(TAG_SIGN_IN_SERVER).assertIsFocused()
    }

    @Test
    fun aFilledFormStartsOnSignInAndOkSubmits() {
        showSignIn(SignInForm(serverEditable = false, username = "zumra", password = "correct horse"))
        composeRule.onNodeWithTag(TAG_SIGN_IN_SUBMIT).assertIsFocused()

        press(TAG_SIGN_IN_SUBMIT, listOf(Key.DirectionCenter))

        assertEquals(1, actions.submitted)
    }

    @Test
    fun theUsernameLeadsDownToThePassword() {
        showSignIn(SignInForm(serverEditable = false))

        press(TAG_SIGN_IN_USERNAME, listOf(Key.DirectionDown))

        composeRule.onNodeWithTag(TAG_SIGN_IN_PASSWORD).assertIsFocused()
    }

    @Test
    fun codeSignInStartsOnTheCode() {
        showSignIn(SignInForm(mode = SignInMode.CODE, serverEditable = false))

        composeRule.onNodeWithTag(TAG_SIGN_IN_CODE).assertIsFocused()
        composeRule.onNodeWithTag(TAG_SIGN_IN_MODE_CODE).assertIsSelected()
    }

    @Test
    fun aRefusedSignInAndAServerSignOutAreExplained() {
        showSignIn(
            SignInForm(
                serverEditable = false,
                status = SignInStatus.Failed(SignInError.INVALID_CREDENTIALS),
                signedOutByServer = true,
            ),
        )

        composeRule.onNodeWithTag(TAG_SIGN_IN_ERROR).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_SIGN_IN_SIGNED_OUT).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun belowThePasswordComeShowPasswordAndRememberMeThenSignIn() {
        showSignIn(SignInForm(serverEditable = false, username = "zumra"))
        composeRule.onNodeWithTag(TAG_SIGN_IN_PASSWORD).assertIsFocused()

        press(TAG_SIGN_IN_PASSWORD, listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SIGN_IN_SHOW_PASSWORD).assertIsFocused().assertIsOff()
        press(TAG_SIGN_IN_SHOW_PASSWORD, listOf(Key.DirectionCenter))
        assertEquals(1, actions.passwordToggles)

        press(TAG_SIGN_IN_SHOW_PASSWORD, listOf(Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_SIGN_IN_REMEMBER).assertIsFocused().assertIsOn()
        press(TAG_SIGN_IN_REMEMBER, listOf(Key.DirectionCenter))
        assertEquals(1, actions.rememberToggles)

        press(TAG_SIGN_IN_REMEMBER, listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SIGN_IN_SUBMIT).assertIsFocused()
    }

    @Test
    fun aShownPasswordAndRememberMeOffAreMarked() {
        showSignIn(SignInForm(serverEditable = false, passwordVisible = true, remember = false))

        composeRule.onNodeWithTag(TAG_SIGN_IN_SHOW_PASSWORD).assertIsOn()
        composeRule.onNodeWithTag(TAG_SIGN_IN_REMEMBER).assertIsOff()
    }

    @Test
    fun whileSigningInTheButtonKeepsFocusShowsProgressAndIgnoresPresses() {
        showSignIn(SignInForm(serverEditable = false, username = "zumra", password = "correct horse", status = SignInStatus.Loading))
        composeRule.onNodeWithTag(TAG_SIGN_IN_SUBMIT).assertIsFocused()
        composeRule.onNodeWithTag(TAG_BUTTON_LOADING, useUnmergedTree = true).assertExists()

        press(TAG_SIGN_IN_SUBMIT, listOf(Key.DirectionCenter))

        assertEquals(0, actions.submitted)
    }

    @Test
    fun theBrandAndTheWelcomeLeadTheSignIn() {
        showSignIn(SignInForm(serverEditable = false))

        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertIsDisplayed().assertContentDescriptionEquals("ZUMROS TV")
        composeRule.onNodeWithText("Tekrar hoş geldin").assertIsDisplayed()
        composeRule.onNodeWithText("Devam etmek için giriş yap").assertIsDisplayed()
    }

    private fun showPairing(status: PairingStatus?, signedOutByServer: Boolean = false) {
        composeRule.setContent {
            ZumrosTheme {
                TvScreen(
                    state = TvUiState(
                        startupComplete = true,
                        overlay = Overlay.SIGN_IN,
                        pairingOnly = true,
                        pairing = status,
                        signIn = SignInForm(signedOutByServer = signedOutByServer),
                    ),
                    actions = actions,
                    onAttachSurface = {},
                    onDetachSurface = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun aPairingBuildShowsTheCodeAndNoPasswordForm() {
        showPairing(PairingStatus.Waiting("7KQ4-MZ2P"))

        assertEquals(0, composeRule.onAllNodes(hasTestTag(TAG_SIGN_IN)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(hasTestTag(TAG_SIGN_IN_PASSWORD)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(TAG_PAIRING).assertIsDisplayed()
        composeRule.onNodeWithText("Bu TV hazırlanıyor").assertIsDisplayed()
        // Shown in two groups; a screen reader hears it letter by letter.
        composeRule.onNodeWithTag(TAG_PAIRING_CODE).assertIsDisplayed()
            .assertTextEquals("7KQ4 - MZ2P")
            .assertContentDescriptionEquals("Eşleştirme kodu: 7 K Q 4 - M Z 2 P")
        composeRule.onNodeWithText("Onay bekleniyor…").assertIsDisplayed()
        composeRule.onNodeWithText("Kod 15 dakika geçerli.").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertContentDescriptionEquals("ZUMROS TV")
        assertEquals("nothing to press while waiting", 0, composeRule.onAllNodes(hasTestTag(TAG_PAIRING_NEW_CODE)).fetchSemanticsNodes().size)
    }

    @Test
    fun anExpiredCodeOffersANewOneWithFocus() {
        showPairing(PairingStatus.Expired)

        composeRule.onNodeWithText("Kodun süresi doldu. Yeni bir kod al.").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_PAIRING_NEW_CODE).assertIsFocused()
        press(TAG_PAIRING_NEW_CODE, listOf(Key.DirectionCenter))
        assertEquals(1, actions.newPairingCodes)
    }

    @Test
    fun aRevokedTvSaysSoAndAFailureSaysWhy() {
        showPairing(PairingStatus.Failed(SignInError.ACCOUNT_DISABLED), signedOutByServer = true)

        composeRule.onNodeWithText("Bu TV'nin erişimi kaldırıldı. Yeniden açmak için kodu yönetim panelinde onayla.").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_PAIRING_ERROR).assertTextEquals("Bu hesap devre dışı. Yöneticiye sor.")
        composeRule.onNodeWithTag(TAG_PAIRING_NEW_CODE).assertIsFocused()
    }

    @Test
    fun offlineTheConnectionScreenReplacesSignInWithTryAgainFocused() {
        composeRule.setContent {
            ZumrosTheme {
                TvScreen(
                    state = TvUiState(startupComplete = true, overlay = Overlay.SIGN_IN, online = false),
                    actions = actions,
                    onAttachSurface = {},
                    onDetachSurface = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodes(hasTestTag(TAG_SIGN_IN)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(TAG_CONNECTION).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_CONNECTION_RETRY).assertIsFocused()
        press(TAG_CONNECTION_RETRY, listOf(Key.DirectionCenter))

        assertEquals(1, actions.connectionChecks)
    }

    @Test
    fun sourcesStartOnThePlayingSourceWhichIsMarkedApartFromFocus() {
        showSources(active = "s2")

        composeRule.onNodeWithTag(sourceTag("s2")).assertIsFocused().assertIsSelected()
        press(sourceTag("s2"), listOf(Key.DirectionDown))

        composeRule.onNodeWithTag(sourceTag("s3")).assertIsFocused().assertIsNotSelected()
        composeRule.onNodeWithTag(sourceTag("s2")).assertIsSelected()
        press(sourceTag("s3"), listOf(Key.DirectionCenter))
        assertEquals(listOf("s3"), actions.chosen)
    }

    @Test
    fun withNoSourceSharedCheckAgainHasFocus() {
        showSources(sources = emptyList(), active = null, status = SourceStatus.Empty)

        composeRule.onNodeWithTag(TAG_SOURCES_STATUS).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_SOURCES_CHECK_AGAIN).assertIsFocused()
        press(TAG_SOURCES_CHECK_AGAIN, listOf(Key.DirectionCenter))

        assertEquals(1, actions.synced)
    }

    @Test
    fun theAccountsActionsAreRowsBelowTheSources() {
        showSources(active = "s3")

        press(sourceTag("s3"), listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SOURCES_CHECK_AGAIN).assertIsFocused()
        press(TAG_SOURCES_CHECK_AGAIN, listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE).assertIsFocused()
        press(TAG_SOURCES_DEVICE_CODE, listOf(Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).assertIsFocused()

        // The last row keeps focus; nothing waits below or beside it.
        press(TAG_SOURCES_SIGN_OUT, listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionLeft))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).assertIsFocused()
    }

    @Test
    fun signingOutAsksFirstWithCancelFocused() {
        showSources(sources = emptyList(), active = null, status = SourceStatus.Removed("News"))
        press(TAG_SOURCES_CHECK_AGAIN, listOf(Key.DirectionDown, Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).assertIsFocused()

        press(TAG_SOURCES_SIGN_OUT, listOf(Key.DirectionCenter))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CANCEL).assertIsFocused()
        press(TAG_SOURCES_SIGN_OUT_CANCEL, listOf(Key.DirectionCenter))
        assertEquals(0, actions.signedOut)

        // Focus is back on the row that asked.
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).assertIsFocused()
        press(TAG_SOURCES_SIGN_OUT, listOf(Key.DirectionCenter))
        press(TAG_SOURCES_SIGN_OUT_CANCEL, listOf(Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CONFIRM).assertIsFocused()
        press(TAG_SOURCES_SIGN_OUT_CONFIRM, listOf(Key.DirectionCenter))

        assertEquals(1, actions.signedOut)
    }

    @Test
    fun aSecondPressWhileTheDeviceCodeIsOnItsWayAsksNothing() {
        showSources(deviceCode = DeviceCode.Loading)

        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE).performScrollTo()
        press(sourceTag("s2"), listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE).assertIsFocused()
        press(TAG_SOURCES_DEVICE_CODE, listOf(Key.DirectionCenter))

        assertEquals(0, actions.deviceCodes)
    }

    @Test
    fun aDeviceCodeIsShownOnceCreated() {
        showSources(deviceCode = DeviceCode.Shown("7KQ4MZ2P", expiresAt = 0))

        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE_VALUE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE).assertIsDisplayed()
    }

    private class Recorder : NoOpActions() {
        var submitted = 0
        var passwordToggles = 0
        var rememberToggles = 0
        var connectionChecks = 0
        var synced = 0
        var signedOut = 0
        val chosen = mutableListOf<String>()

        override fun onSignInSubmit() {
            submitted++
        }

        override fun onTogglePasswordVisible() {
            passwordToggles++
        }

        override fun onToggleRememberSession() {
            rememberToggles++
        }

        override fun onCheckConnection() {
            connectionChecks++
        }

        var newPairingCodes = 0
        var deviceCodes = 0

        override fun onNewPairingCode() {
            newPairingCodes++
        }

        override fun onCreateDeviceCode() {
            deviceCodes++
        }

        override fun onSyncNow() {
            synced++
        }

        override fun onSignOut() {
            signedOut++
        }

        override fun onSourceSelected(id: String) {
            chosen += id
        }
    }
}
