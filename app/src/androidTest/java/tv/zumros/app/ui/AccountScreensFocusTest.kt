package tv.zumros.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import tv.zumros.app.ui.account.SourcesScreen
import tv.zumros.app.ui.account.TAG_SIGN_IN_CODE
import tv.zumros.app.ui.account.TAG_SIGN_IN_ERROR
import tv.zumros.app.ui.account.TAG_SIGN_IN_MODE_CODE
import tv.zumros.app.ui.account.TAG_SIGN_IN_MODE_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_PASSWORD
import tv.zumros.app.ui.account.TAG_SIGN_IN_SERVER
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
    fun signingOutAsksFirstWithCancelFocused() {
        showSources(sources = emptyList(), active = null, status = SourceStatus.Removed("News"))
        press(TAG_SOURCES_CHECK_AGAIN, listOf(Key.DirectionRight, Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT).assertIsFocused()

        press(TAG_SOURCES_SIGN_OUT, listOf(Key.DirectionCenter))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CANCEL).assertIsFocused()
        press(TAG_SOURCES_SIGN_OUT_CANCEL, listOf(Key.DirectionCenter))
        assertEquals(0, actions.signedOut)

        composeRule.onNodeWithTag(TAG_SOURCES_CHECK_AGAIN).assertIsFocused()
        press(TAG_SOURCES_CHECK_AGAIN, listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionCenter))
        press(TAG_SOURCES_SIGN_OUT_CANCEL, listOf(Key.DirectionRight))
        composeRule.onNodeWithTag(TAG_SOURCES_SIGN_OUT_CONFIRM).assertIsFocused()
        press(TAG_SOURCES_SIGN_OUT_CONFIRM, listOf(Key.DirectionCenter))

        assertEquals(1, actions.signedOut)
    }

    @Test
    fun aDeviceCodeIsShownOnceCreated() {
        showSources(deviceCode = DeviceCode.Shown("7KQ4MZ2P", expiresAt = 0))

        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE_VALUE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_SOURCES_DEVICE_CODE).assertIsDisplayed()
    }

    private class Recorder : NoOpActions() {
        var submitted = 0
        var synced = 0
        var signedOut = 0
        val chosen = mutableListOf<String>()

        override fun onSignInSubmit() {
            submitted++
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
