package tv.zumros.app.ui.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.ui.ChannelEditor
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes

/** The open editor of one channel. It takes focus when it opens or changes step; Back closes it. */
@Composable
internal fun ChannelEditorPanel(
    editor: ChannelEditor,
    lineup: Lineup,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    val index = lineup.playlist.indexOfKey(editor.key)
    if (index < 0) return
    val channel = lineup.playlist.channels[index]
    val number = lineup.numberAt(index)
    val firstFocus = remember { FocusRequester() }
    // Holding OK on a row opens this panel; the rest of that press must not click the option that now has focus.
    val pressed = remember(editor::class) { HashSet<Key>() }

    Column(
        modifier = modifier
            .testTag(TAG_CHANNEL_EDITOR)
            .onPreviewKeyEvent { event -> swallowUnpressedOk(event, pressed) }
            .width(ZumrosDimens.EditorPanelWidth)
            .border(ZumrosDimens.BorderThin, ZumrosColors.SurfaceRaised, ZumrosShapes.Panel)
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
            .padding(ZumrosDimens.SpaceL),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        Text(
            text = stringResource(R.string.channel_number_and_name, number, channelDisplayName(channel.name, number)),
            style = MaterialTheme.typography.titleLarge,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        when (editor) {
            is ChannelEditor.Options -> OptionsStep(editor.key, lineup, index, firstFocus, actions)
            is ChannelEditor.Numbering -> NumberingStep(editor, channelDisplayName(channel.name, number), firstFocus, actions)
            is ChannelEditor.ConfirmReset -> ResetStep(firstFocus, actions)
            is ChannelEditor.Moving -> Unit
        }
    }
    LaunchedEffect(editor::class) { requestSafely(firstFocus) }
}

/** Lets an OK release or repeat through only if its first press happened inside the panel. */
private fun swallowUnpressedOk(event: KeyEvent, pressed: MutableSet<Key>): Boolean {
    if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return false
    return when (event.type) {
        KeyEventType.KeyDown -> if (event.nativeKeyEvent.repeatCount == 0) {
            pressed += event.key
            false
        } else {
            event.key !in pressed
        }

        KeyEventType.KeyUp -> !pressed.remove(event.key)
        else -> false
    }
}

@Composable
private fun OptionsStep(key: String, lineup: Lineup, index: Int, firstFocus: FocusRequester, actions: TvActions) {
    val favorite = lineup.isFavorite(index)
    val hidden = lineup.isHidden(index)
    OptionButton(
        text = stringResource(if (favorite) R.string.options_remove_favorite else R.string.options_add_favorite),
        onClick = { actions.onToggleFavorite(key) },
        modifier = Modifier.focusRequester(firstFocus).testTag(TAG_OPTION_FAVORITE),
    )
    OptionButton(
        text = stringResource(if (hidden) R.string.options_show else R.string.options_hide),
        onClick = { actions.onToggleHidden(key) },
        modifier = Modifier.testTag(TAG_OPTION_HIDE),
    )
    OptionButton(
        text = stringResource(R.string.options_move),
        onClick = { actions.onStartMove(key) },
        modifier = Modifier.testTag(TAG_OPTION_MOVE),
    )
    OptionButton(
        text = stringResource(R.string.options_number),
        onClick = { actions.onStartNumbering(key) },
        modifier = Modifier.testTag(TAG_OPTION_NUMBER),
    )
    if (lineup.customNumbering) {
        OptionButton(
            text = stringResource(R.string.options_reset),
            onClick = { actions.onResetNumberingRequested(key) },
            modifier = Modifier.testTag(TAG_OPTION_RESET),
        )
    }
    OptionButton(
        text = stringResource(R.string.action_cancel),
        onClick = actions::onCloseEditor,
        modifier = Modifier.testTag(TAG_EDITOR_CANCEL),
    )
}

@Composable
private fun NumberingStep(
    editor: ChannelEditor.Numbering,
    channelName: String,
    firstFocus: FocusRequester,
    actions: TvActions,
) {
    Text(
        text = stringResource(R.string.number_title, channelName),
        style = MaterialTheme.typography.bodyLarge,
        color = ZumrosColors.TextSecondary,
    )
    ZumrosTextField(
        value = editor.text,
        onValueChange = actions::onNumberTextChanged,
        placeholder = "",
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done,
        onImeAction = actions::onNumberSubmit,
        modifier = Modifier.focusRequester(firstFocus).testTag(TAG_NUMBER_FIELD),
    )
    Text(
        text = if (editor.invalid) {
            stringResource(R.string.number_invalid, Lineup.MAX_NUMBER)
        } else {
            stringResource(R.string.number_hint)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (editor.invalid) ZumrosColors.Error else ZumrosColors.TextSecondary,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
        ZumrosButton(
            text = stringResource(R.string.action_save),
            onClick = actions::onNumberSubmit,
            primary = true,
            modifier = Modifier.testTag(TAG_NUMBER_SAVE),
        )
        ZumrosButton(
            text = stringResource(R.string.action_cancel),
            onClick = actions::onCloseEditor,
            modifier = Modifier.testTag(TAG_EDITOR_CANCEL),
        )
    }
}

@Composable
private fun ResetStep(firstFocus: FocusRequester, actions: TvActions) {
    Text(
        text = stringResource(R.string.reset_title),
        style = MaterialTheme.typography.titleMedium,
        color = ZumrosColors.TextPrimary,
    )
    Text(
        text = stringResource(R.string.reset_body),
        style = MaterialTheme.typography.bodyMedium,
        color = ZumrosColors.TextSecondary,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
        // Cancel first: this replaces every custom number at once.
        ZumrosButton(
            text = stringResource(R.string.action_cancel),
            onClick = actions::onCloseEditor,
            modifier = Modifier.focusRequester(firstFocus).testTag(TAG_EDITOR_CANCEL),
        )
        ZumrosButton(
            text = stringResource(R.string.reset_confirm),
            onClick = actions::onResetNumberingConfirmed,
            modifier = Modifier.testTag(TAG_RESET_CONFIRM),
        )
    }
}

@Composable
private fun OptionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ZumrosButton(text = text, onClick = onClick, modifier = modifier.fillMaxWidth())
}

const val TAG_CHANNEL_EDITOR = "channel-editor"
const val TAG_OPTION_FAVORITE = "option-favorite"
const val TAG_OPTION_HIDE = "option-hide"
const val TAG_OPTION_MOVE = "option-move"
const val TAG_OPTION_NUMBER = "option-number"
const val TAG_OPTION_RESET = "option-reset"
const val TAG_EDITOR_CANCEL = "editor-cancel"
const val TAG_NUMBER_FIELD = "number-field"
const val TAG_NUMBER_SAVE = "number-save"
const val TAG_RESET_CONFIRM = "reset-confirm"
