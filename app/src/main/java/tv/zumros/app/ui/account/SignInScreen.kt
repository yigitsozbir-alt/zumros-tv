package tv.zumros.app.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.SignInForm
import tv.zumros.app.ui.SignInMode
import tv.zumros.app.ui.SignInStatus
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTab
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.signInErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * Sign-in with the username and password the administrator gave, or with a one-time code from a
 * device that is already signed in (easier with a remote). There is no registration: accounts
 * exist only on the server. Channels arrive from the account after sign-in.
 */
@Composable
fun SignInScreen(
    form: SignInForm,
    testModeAvailable: Boolean,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    val serverFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val loading = form.status == SignInStatus.Loading
    val layout = LocalScreenLayout.current

    Box(
        modifier = modifier
            .testTag(TAG_SIGN_IN)
            .fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Background)
            // On a phone the form scrolls above the keyboard.
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ZumrosDimens.FormContentWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                color = ZumrosColors.Accent,
            )
            Text(
                text = stringResource(R.string.signin_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
            )
            Text(
                text = stringResource(R.string.signin_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
            if (form.signedOutByServer) {
                Text(
                    text = stringResource(R.string.signin_signed_out_by_server),
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZumrosColors.Error,
                    modifier = Modifier.testTag(TAG_SIGN_IN_SIGNED_OUT),
                )
            }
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
                FieldLabel(stringResource(R.string.signin_server_label))
                ZumrosTextField(
                    value = form.server,
                    onValueChange = actions::onSignInServerChanged,
                    placeholder = stringResource(R.string.signin_server_placeholder),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                    enabled = !loading,
                    modifier = Modifier.focusRequester(serverFocus).testTag(TAG_SIGN_IN_SERVER),
                )
            }
            when (form.mode) {
                SignInMode.PASSWORD -> {
                    FieldLabel(stringResource(R.string.signin_username_label))
                    ZumrosTextField(
                        value = form.username,
                        onValueChange = actions::onSignInUsernameChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                        enabled = !loading,
                        modifier = Modifier.focusRequester(usernameFocus).testTag(TAG_SIGN_IN_USERNAME),
                    )
                    FieldLabel(stringResource(R.string.signin_password_label))
                    ZumrosTextField(
                        value = form.password,
                        onValueChange = actions::onSignInPasswordChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Go,
                        onImeAction = actions::onSignInSubmit,
                        password = true,
                        enabled = !loading,
                        modifier = Modifier.focusRequester(passwordFocus).testTag(TAG_SIGN_IN_PASSWORD),
                    )
                }

                SignInMode.CODE -> {
                    FieldLabel(stringResource(R.string.signin_code_label))
                    ZumrosTextField(
                        value = form.code,
                        onValueChange = actions::onSignInCodeChanged,
                        placeholder = "",
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Go,
                        onImeAction = actions::onSignInSubmit,
                        enabled = !loading,
                        modifier = Modifier.focusRequester(codeFocus).testTag(TAG_SIGN_IN_CODE),
                    )
                    Text(
                        text = stringResource(R.string.signin_code_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZumrosColors.TextSecondary,
                    )
                }
            }
            // Above the button, so it is in view while the button keeps focus.
            SignInStatusLine(form.status)
            ZumrosButton(
                text = stringResource(R.string.signin_submit),
                onClick = actions::onSignInSubmit,
                primary = true,
                enabled = !loading,
                modifier = Modifier.focusRequester(submitFocus).testTag(TAG_SIGN_IN_SUBMIT),
            )
            Text(
                text = stringResource(R.string.signin_legal_notice),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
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
    // Focus goes to the first thing left to fill in, so a TV user rarely has to navigate.
    LaunchedEffect(form.mode) {
        when {
            form.serverEditable && form.server.isBlank() -> serverFocus.requestFocus()
            form.mode == SignInMode.CODE -> if (form.code.isBlank()) codeFocus.requestFocus() else submitFocus.requestFocus()
            form.username.isBlank() -> usernameFocus.requestFocus()
            form.password.isBlank() -> passwordFocus.requestFocus()
            else -> submitFocus.requestFocus()
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = ZumrosColors.TextSecondary)
}

@Composable
private fun SignInStatusLine(status: SignInStatus) {
    when (status) {
        SignInStatus.Idle -> Unit
        SignInStatus.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(
                text = stringResource(R.string.signin_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
        }

        is SignInStatus.Failed -> Text(
            text = signInErrorText(status.error, status.retryAfterSeconds),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.Error,
            modifier = Modifier.testTag(TAG_SIGN_IN_ERROR),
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
const val TAG_SIGN_IN_ERROR = "sign-in-error"
const val TAG_SIGN_IN_TEST_CHANNELS = "sign-in-test-channels"
