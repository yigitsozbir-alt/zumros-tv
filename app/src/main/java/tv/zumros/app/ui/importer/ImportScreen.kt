package tv.zumros.app.ui.importer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.ImportStatus
import tv.zumros.app.ui.SourceForm
import tv.zumros.app.ui.XtreamFields
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.playlistErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

@Composable
fun ImportScreen(
    url: String,
    status: ImportStatus,
    testModeAvailable: Boolean,
    form: SourceForm,
    xtream: XtreamFields,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onUseTestChannels: () -> Unit,
    onFormSelected: (SourceForm) -> Unit,
    onXtreamServerChange: (String) -> Unit,
    onXtreamUsernameChange: (String) -> Unit,
    onXtreamPasswordChange: (String) -> Unit,
    onXtreamSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fieldFocus = remember { FocusRequester() }
    val loadFocus = remember { FocusRequester() }
    val serverFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val signInFocus = remember { FocusRequester() }
    val loading = status == ImportStatus.Loading

    Box(
        modifier = modifier
            .testTag(TAG_IMPORT)
            .fillMaxSize()
            .background(ZumrosColors.Background)
            .padding(horizontal = ZumrosDimens.SafeHorizontal, vertical = ZumrosDimens.SafeVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(ZumrosDimens.ImportContentWidth)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                color = ZumrosColors.Accent,
            )
            Text(
                text = stringResource(if (form == SourceForm.XTREAM) R.string.xtream_title else R.string.import_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
            )
            Text(
                text = stringResource(R.string.import_legal_notice),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
                SourceTab(
                    text = stringResource(R.string.source_tab_playlist),
                    selected = form == SourceForm.PLAYLIST_URL,
                    onClick = { onFormSelected(SourceForm.PLAYLIST_URL) },
                    modifier = Modifier.testTag(TAG_SOURCE_PLAYLIST),
                )
                SourceTab(
                    text = stringResource(R.string.source_tab_xtream),
                    selected = form == SourceForm.XTREAM,
                    onClick = { onFormSelected(SourceForm.XTREAM) },
                    modifier = Modifier.testTag(TAG_SOURCE_XTREAM),
                )
            }
            when (form) {
                SourceForm.PLAYLIST_URL -> PlaylistForm(
                    url = url,
                    loading = loading,
                    testModeAvailable = testModeAvailable,
                    fieldFocus = fieldFocus,
                    loadFocus = loadFocus,
                    onUrlChange = onUrlChange,
                    onSubmit = onSubmit,
                    onUseTestChannels = onUseTestChannels,
                )

                SourceForm.XTREAM -> XtreamForm(
                    fields = xtream,
                    loading = loading,
                    serverFocus = serverFocus,
                    usernameFocus = usernameFocus,
                    passwordFocus = passwordFocus,
                    signInFocus = signInFocus,
                    onServerChange = onXtreamServerChange,
                    onUsernameChange = onXtreamUsernameChange,
                    onPasswordChange = onXtreamPasswordChange,
                    onSubmit = onXtreamSubmit,
                )
            }
            ImportStatusLine(status, form)
        }
    }
    LaunchedEffect(form) {
        when {
            form == SourceForm.PLAYLIST_URL -> if (url.isBlank()) fieldFocus.requestFocus() else loadFocus.requestFocus()
            xtream.server.isBlank() -> serverFocus.requestFocus()
            xtream.username.isBlank() -> usernameFocus.requestFocus()
            xtream.password.isBlank() -> passwordFocus.requestFocus()
            else -> signInFocus.requestFocus()
        }
    }
}

@Composable
private fun PlaylistForm(
    url: String,
    loading: Boolean,
    testModeAvailable: Boolean,
    fieldFocus: FocusRequester,
    loadFocus: FocusRequester,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onUseTestChannels: () -> Unit,
) {
    Text(
        text = stringResource(R.string.import_url_label),
        style = MaterialTheme.typography.labelLarge,
        color = ZumrosColors.TextSecondary,
    )
    ZumrosTextField(
        value = url,
        onValueChange = onUrlChange,
        placeholder = stringResource(R.string.import_url_placeholder),
        keyboardType = KeyboardType.Uri,
        imeAction = ImeAction.Go,
        onImeAction = onSubmit,
        modifier = Modifier.focusRequester(fieldFocus).testTag(TAG_IMPORT_URL),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
        ZumrosButton(
            text = stringResource(R.string.import_load),
            onClick = onSubmit,
            primary = true,
            enabled = !loading,
            modifier = Modifier.focusRequester(loadFocus).testTag(TAG_IMPORT_LOAD),
        )
        if (testModeAvailable) {
            ZumrosButton(
                text = stringResource(R.string.import_test_channels),
                onClick = onUseTestChannels,
                enabled = !loading,
                modifier = Modifier.testTag(TAG_IMPORT_TEST_CHANNELS),
            )
        }
    }
    if (testModeAvailable) {
        Text(
            text = stringResource(R.string.import_test_channels_note),
            style = MaterialTheme.typography.bodySmall,
            color = ZumrosColors.TextSecondary,
        )
    }
}

@Composable
private fun XtreamForm(
    fields: XtreamFields,
    loading: Boolean,
    serverFocus: FocusRequester,
    usernameFocus: FocusRequester,
    passwordFocus: FocusRequester,
    signInFocus: FocusRequester,
    onServerChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    FieldLabel(stringResource(R.string.xtream_server_label))
    ZumrosTextField(
        value = fields.server,
        onValueChange = onServerChange,
        placeholder = stringResource(R.string.xtream_server_placeholder),
        keyboardType = KeyboardType.Uri,
        imeAction = ImeAction.Next,
        modifier = Modifier.focusRequester(serverFocus).testTag(TAG_XTREAM_SERVER),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
            FieldLabel(stringResource(R.string.xtream_username_label))
            ZumrosTextField(
                value = fields.username,
                onValueChange = onUsernameChange,
                placeholder = "",
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Next,
                modifier = Modifier.focusRequester(usernameFocus).testTag(TAG_XTREAM_USERNAME),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
            FieldLabel(stringResource(R.string.xtream_password_label))
            ZumrosTextField(
                value = fields.password,
                onValueChange = onPasswordChange,
                placeholder = "",
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Go,
                onImeAction = onSubmit,
                password = true,
                modifier = Modifier.focusRequester(passwordFocus).testTag(TAG_XTREAM_PASSWORD),
            )
        }
    }
    ZumrosButton(
        text = stringResource(R.string.xtream_sign_in),
        onClick = onSubmit,
        primary = true,
        enabled = !loading,
        modifier = Modifier.focusRequester(signInFocus).testTag(TAG_XTREAM_SIGN_IN),
    )
    Text(
        text = stringResource(R.string.xtream_privacy_note),
        style = MaterialTheme.typography.bodySmall,
        color = ZumrosColors.TextSecondary,
    )
}

@Composable
private fun FieldLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = ZumrosColors.TextSecondary)
}

/** Selection is shown by fill and text colour; focus keeps the turquoise border, so the two never look alike. */
@Composable
private fun SourceTab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { this.selected = selected },
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent,
            contentColor = if (selected) ZumrosColors.TextPrimary else ZumrosColors.TextSecondary,
            focusedContainerColor = ZumrosColors.SurfaceRaised,
            focusedContentColor = ZumrosColors.TextPrimary,
            pressedContainerColor = ZumrosColors.SurfaceRaised,
            pressedContentColor = ZumrosColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(ZumrosDimens.FocusBorder, ZumrosColors.Accent), shape = ZumrosShapes.Panel),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = ZumrosMotion.FOCUSED_SCALE),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        )
    }
}

@Composable
private fun ImportStatusLine(status: ImportStatus, form: SourceForm) {
    when (status) {
        ImportStatus.Idle -> Unit
        ImportStatus.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(
                text = stringResource(if (form == SourceForm.XTREAM) R.string.xtream_signing_in else R.string.import_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
        }

        is ImportStatus.Failed -> Text(
            text = playlistErrorText(status.error),
            style = MaterialTheme.typography.bodyLarge,
            color = ZumrosColors.Error,
            modifier = Modifier.testTag(TAG_IMPORT_ERROR),
        )
    }
}

const val TAG_IMPORT = "import"
const val TAG_IMPORT_URL = "import-url"
const val TAG_IMPORT_LOAD = "import-load"
const val TAG_IMPORT_TEST_CHANNELS = "import-test-channels"
const val TAG_IMPORT_ERROR = "import-error"
const val TAG_SOURCE_PLAYLIST = "source-playlist"
const val TAG_SOURCE_XTREAM = "source-xtream"
const val TAG_XTREAM_SERVER = "xtream-server"
const val TAG_XTREAM_USERNAME = "xtream-username"
const val TAG_XTREAM_PASSWORD = "xtream-password"
const val TAG_XTREAM_SIGN_IN = "xtream-sign-in"
