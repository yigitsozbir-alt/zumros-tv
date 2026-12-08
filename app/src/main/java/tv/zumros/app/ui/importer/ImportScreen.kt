package tv.zumros.app.ui.importer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.ImportStatus
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.playlistErrorText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

@Composable
fun ImportScreen(
    url: String,
    status: ImportStatus,
    testModeAvailable: Boolean,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onUseTestChannels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fieldFocus = remember { FocusRequester() }
    val loadFocus = remember { FocusRequester() }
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
            modifier = Modifier.width(ZumrosDimens.ImportContentWidth),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                color = ZumrosColors.Accent,
            )
            Text(
                text = stringResource(R.string.import_title),
                style = MaterialTheme.typography.headlineMedium,
                color = ZumrosColors.TextPrimary,
            )
            Text(
                text = stringResource(R.string.import_legal_notice),
                style = MaterialTheme.typography.bodyLarge,
                color = ZumrosColors.TextSecondary,
            )
            Text(
                text = stringResource(R.string.import_url_label),
                style = MaterialTheme.typography.labelLarge,
                color = ZumrosColors.TextSecondary,
            )
            UrlField(
                value = url,
                onValueChange = onUrlChange,
                onSubmit = onSubmit,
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
            ImportStatusLine(status)
        }
    }
    LaunchedEffect(Unit) {
        if (url.isBlank()) fieldFocus.requestFocus() else loadFocus.requestFocus()
    }
}

@Composable
private fun ImportStatusLine(status: ImportStatus) {
    when (status) {
        ImportStatus.Idle -> Unit
        ImportStatus.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
            Text(
                text = stringResource(R.string.import_loading),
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

@Composable
private fun UrlField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleMedium.copy(color = ZumrosColors.TextPrimary),
        cursorBrush = SolidColor(ZumrosColors.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = {
            keyboard?.hide()
            onSubmit()
        }),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            // Some TV remotes send OK as ENTER rather than DPAD_CENTER; both should open the keyboard.
            .onPreviewKeyEvent { event ->
                val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                if (select && event.type == KeyEventType.KeyUp) {
                    keyboard?.show()
                    true
                } else {
                    false
                }
            }
            .border(
                width = if (focused) ZumrosDimens.FocusBorder else ZumrosDimens.BorderThin,
                color = if (focused) ZumrosColors.Accent else ZumrosColors.SurfaceRaised,
                shape = ZumrosShapes.Panel,
            )
            .background(ZumrosColors.SurfaceRaised, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceM),
        decorationBox = { innerTextField ->
            Box {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.import_url_placeholder),
                        style = MaterialTheme.typography.titleMedium,
                        color = ZumrosColors.TextSecondary,
                    )
                }
                innerTextField()
            }
        },
    )
}

const val TAG_IMPORT = "import"
const val TAG_IMPORT_URL = "import-url"
const val TAG_IMPORT_LOAD = "import-load"
const val TAG_IMPORT_TEST_CHANNELS = "import-test-channels"
const val TAG_IMPORT_ERROR = "import-error"
