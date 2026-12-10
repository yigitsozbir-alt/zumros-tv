package tv.zumros.app.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.SignInForm
import tv.zumros.app.ui.SignInMode
import tv.zumros.app.ui.SignInStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.brand.BrandMark
import tv.zumros.app.ui.brand.BrandMarkSize
import tv.zumros.app.ui.brand.brandBackground
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosCheckbox
import tv.zumros.app.ui.components.ZumrosTab
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.signInErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

/**
 * Sign-in with the username and password the administrator gave, or with a one-time code from a
 * device that is already signed in (easier with a remote). There is no registration: accounts
 * exist only on the server. Channels arrive from the account after sign-in.
 *
 * On a wide screen (a TV, a phone turned sideways) the brand stands on the left and the form in
 * a card on the right, so nothing scrolls on the TV; upright on a phone they stack and scroll
 * above the keyboard. D-pad order: fields, Show password, Remember me, Sign in.
 */
@Composable
fun SignInScreen(
    form: SignInForm,
    testModeAvailable: Boolean,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    val focus = remember { SignInFocus() }
    val layout = LocalScreenLayout.current

    BoxWithConstraints(
        modifier = modifier
            .testTag(TAG_SIGN_IN)
            .fillMaxSize()
            .blockTouchesBelow()
            .brandBackground()
            // On a phone the form scrolls above the keyboard.
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
    ) {
        if (maxWidth >= ZumrosDimens.SIGN_IN_TWO_PANE_MIN_WIDTH_DP.dp) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
                ) {
                    SignInHeading(form)
                    LegalNotice()
                }
                SignInCard(
                    form = form,
                    testModeAvailable = testModeAvailable,
                    actions = actions,
                    focus = focus,
                    modifier = Modifier
                        .width(ZumrosDimens.SignInCardWidth)
                        .fillMaxHeight()
                        .wrapContentHeight(Alignment.CenterVertically),
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = ZumrosDimens.FormContentWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL),
            ) {
                SignInHeading(form)
                SignInCard(form = form, testModeAvailable = testModeAvailable, actions = actions, focus = focus, scrolls = false)
                LegalNotice()
            }
        }
    }
    // Focus goes to the first thing left to fill in, so a TV user rarely has to navigate.
    LaunchedEffect(form.mode) {
        when {
            form.serverEditable && form.server.isBlank() -> focus.server.requestFocus()
            form.mode == SignInMode.CODE -> if (form.code.isBlank()) focus.code.requestFocus() else focus.submit.requestFocus()
            form.username.isBlank() -> focus.username.requestFocus()
            form.password.isBlank() -> focus.password.requestFocus()
            else -> focus.submit.requestFocus()
        }
    }
}

private class SignInFocus {
    val server = FocusRequester()
    val username = FocusRequester()
    val password = FocusRequester()
    val code = FocusRequester()
    val showPassword = FocusRequester()
    val submit = FocusRequester()
}

@Composable
private fun SignInHeading(form: SignInForm) {
    Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        BrandMark(size = BrandMarkSize.Medium)
        Spacer(Modifier.height(ZumrosDimens.SpaceM))
        Text(
            text = stringResource(R.string.signin_title),
            style = MaterialTheme.typography.headlineLarge,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.signin_subtitle),
            style = MaterialTheme.typography.titleMedium,
            color = ZumrosColors.TextSecondary,
        )
        if (form.signedOutByServer) {
            Spacer(Modifier.height(ZumrosDimens.SpaceS))
            Text(
                text = stringResource(R.string.signin_signed_out_by_server),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.Error,
                modifier = Modifier.testTag(TAG_SIGN_IN_SIGNED_OUT),
            )
        }
    }
}

@Composable
private fun LegalNotice() {
    Text(
        text = stringResource(R.string.signin_intro) + " " + stringResource(R.string.signin_legal_notice),
        style = MaterialTheme.typography.bodySmall,
        color = ZumrosColors.TextSecondary,
    )
}

@Composable
private fun SignInCard(
    form: SignInForm,
    testModeAvailable: Boolean,
    actions: TvActions,
    focus: SignInFocus,
    modifier: Modifier = Modifier,
    scrolls: Boolean = true,
) {
    val loading = form.status == SignInStatus.Loading
    Column(
        modifier = modifier
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
            .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(ZumrosDimens.SpaceL),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            ZumrosTab(
                text = stringResource(R.string.signin_mode_password),
                selected = form.mode == SignInMode.PASSWORD,
                onClick = { actions.onSignInModeSelected(SignInMode.PASSWORD) },
                modifier = Modifier.testTag(TAG_SIGN_IN_MODE_PASSWORD),
            )
            ZumrosTab(
                text = stringResource(R.string.signin_mode_code),
                selected = form.mode == SignInMode.CODE,
                onClick = { actions.onSignInModeSelected(SignInMode.CODE) },
                modifier = Modifier.testTag(TAG_SIGN_IN_MODE_CODE),
            )
        }
        if (form.serverEditable) {
            LabelledField(stringResource(R.string.signin_server_label)) {
                ZumrosTextField(
                    value = form.server,
                    onValueChange = actions::onSignInServerChanged,
                    placeholder = stringResource(R.string.signin_server_placeholder),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                    enabled = !loading,
                    modifier = Modifier.focusRequester(focus.server).testTag(TAG_SIGN_IN_SERVER),
                )
            }
        }
        when (form.mode) {
            SignInMode.PASSWORD -> {
                LabelledField(stringResource(R.string.signin_username_label)) {
                    ZumrosTextField(
                        value = form.username,
                        onValueChange = actions::onSignInUsernameChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                        enabled = !loading,
                        modifier = Modifier.focusRequester(focus.username).testTag(TAG_SIGN_IN_USERNAME),
                    )
                }
                LabelledField(stringResource(R.string.signin_password_label)) {
                    ZumrosTextField(
                        value = form.password,
                        onValueChange = actions::onSignInPasswordChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Go,
                        onImeAction = actions::onSignInSubmit,
                        password = !form.passwordVisible,
                        enabled = !loading,
                        // Straight down to Show password, the first choice under the field, not the one nearer its middle.
                        modifier = Modifier
                            .focusProperties { down = focus.showPassword }
                            .focusRequester(focus.password)
                            .testTag(TAG_SIGN_IN_PASSWORD),
                    )
                }
            }

            SignInMode.CODE -> {
                LabelledField(stringResource(R.string.signin_code_label)) {
                    ZumrosTextField(
                        value = form.code,
                        onValueChange = actions::onSignInCodeChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Go,
                        onImeAction = actions::onSignInSubmit,
                        enabled = !loading,
                        modifier = Modifier.focusRequester(focus.code).testTag(TAG_SIGN_IN_CODE),
                    )
                }
                Text(
                    text = stringResource(R.string.signin_code_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZumrosColors.TextSecondary,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            if (form.mode == SignInMode.PASSWORD) {
                ZumrosCheckbox(
                    text = stringResource(R.string.signin_show_password),
                    checked = form.passwordVisible,
                    onToggle = actions::onTogglePasswordVisible,
                    modifier = Modifier.focusRequester(focus.showPassword).testTag(TAG_SIGN_IN_SHOW_PASSWORD),
                )
            }
            ZumrosCheckbox(
                text = stringResource(R.string.signin_remember),
                checked = form.remember,
                onToggle = actions::onToggleRememberSession,
                enabled = !loading,
                modifier = Modifier.testTag(TAG_SIGN_IN_REMEMBER),
            )
        }
        // Above the button, so it is in view while the button keeps focus.
        (form.status as? SignInStatus.Failed)?.let { failed -> SignInErrorPanel(failed) }
        ZumrosButton(
            text = stringResource(if (loading) R.string.signin_loading else R.string.signin_submit),
            onClick = actions::onSignInSubmit,
            primary = true,
            loading = loading,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus.submit)
                .testTag(TAG_SIGN_IN_SUBMIT),
        )
        if (testModeAvailable) {
            ZumrosButton(
                text = stringResource(R.string.test_channels_use),
                onClick = actions::onUseTestChannels,
                enabled = !loading,
                modifier = Modifier.testTag(TAG_SIGN_IN_TEST_CHANNELS),
            )
            Text(
                text = stringResource(R.string.test_channels_note),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun LabelledField(label: String, field: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = ZumrosColors.TextSecondary)
        field()
    }
}

/** Why the sign-in failed, as a marked panel that screen readers announce when it appears. */
@Composable
private fun SignInErrorPanel(status: SignInStatus.Failed) {
    Row(
        modifier = Modifier
            .testTag(TAG_SIGN_IN_ERROR)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(ZumrosColors.ErrorContainer, ZumrosShapes.Panel)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Box(
            Modifier
                .width(ZumrosDimens.ErrorMarkWidth)
                .fillMaxHeight()
                .background(ZumrosColors.Error, ZumrosShapes.Panel),
        )
        Text(
            text = signInErrorText(status.error, status.retryAfterSeconds),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.TextPrimary,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}

const val TAG_SIGN_IN = "sign-in"
const val TAG_SIGN_IN_SIGNED_OUT = "sign-in-signed-out"
const val TAG_SIGN_IN_MODE_PASSWORD = "sign-in-mode-password"
const val TAG_SIGN_IN_MODE_CODE = "sign-in-mode-code"
const val TAG_SIGN_IN_SERVER = "sign-in-server"
const val TAG_SIGN_IN_USERNAME = "sign-in-username"
const val TAG_SIGN_IN_PASSWORD = "sign-in-password"
const val TAG_SIGN_IN_CODE = "sign-in-code"
const val TAG_SIGN_IN_SUBMIT = "sign-in-submit"
const val TAG_SIGN_IN_SHOW_PASSWORD = "sign-in-show-password"
const val TAG_SIGN_IN_REMEMBER = "sign-in-remember"
const val TAG_SIGN_IN_ERROR = "sign-in-error"
const val TAG_SIGN_IN_TEST_CHANNELS = "sign-in-test-channels"
