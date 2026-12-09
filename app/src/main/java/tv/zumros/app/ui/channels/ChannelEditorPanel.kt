package tv.zumros.app.ui.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.ui.BackupAddressError
import tv.zumros.app.ui.ChannelEditor
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import java.net.URI
import java.net.URISyntaxException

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
    val backups = lineup.backupsOf(editor.key)

    Column(
        modifier = modifier
            .testTag(TAG_CHANNEL_EDITOR)
            .onPreviewKeyEvent { event -> swallowUnpressedOk(event, pressed) }
            .width(ZumrosDimens.EditorPanelWidth)
            .heightIn(max = ZumrosDimens.EditorPanelMaxHeight)
            .border(ZumrosDimens.BorderThin, ZumrosColors.SurfaceRaised, ZumrosShapes.Panel)
            .background(ZumrosColors.Surface, ZumrosShapes.Panel)
            // Four backups and their suggestions can be taller than the screen; focus scrolls them into view.
            .verticalScroll(rememberScrollState())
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
            is ChannelEditor.Backups -> BackupsStep(editor, lineup, backups, firstFocus, actions)
            is ChannelEditor.BackupAddress ->
                BackupAddressStep(editor, channelDisplayName(channel.name, number), firstFocus, actions)
            is ChannelEditor.Moving -> Unit
        }
    }
    // Linking or removing a backup removes the row that had focus, so focus starts again at the top.
    val focusKey: Any? = if (editor is ChannelEditor.Backups) backups to editor.suggestions else null
    LaunchedEffect(editor::class, focusKey) { requestSafely(firstFocus) }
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
    OptionButton(
        text = stringResource(R.string.options_backups),
        onClick = { actions.onOpenBackups(key) },
        modifier = Modifier.testTag(TAG_OPTION_BACKUPS),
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

/** Linked backups (OK removes one), suggestions (OK links one), then typing an address. */
@Composable
private fun BackupsStep(
    editor: ChannelEditor.Backups,
    lineup: Lineup,
    backups: List<StreamBackup>,
    firstFocus: FocusRequester,
    actions: TvActions,
) {
    val key = editor.key
    val full = backups.size >= StreamBackup.MAX_PER_CHANNEL
    val suggestions = editor.suggestions?.takeUnless { full }.orEmpty()
    // The first row takes focus, whichever kind it is.
    val first = when {
        backups.isNotEmpty() -> backupTag(0)
        suggestions.isNotEmpty() -> suggestionTag(suggestions[0])
        !full -> TAG_BACKUP_ADDRESS
        else -> TAG_EDITOR_CANCEL
    }
    fun row(tag: String) = (if (tag == first) Modifier.focusRequester(firstFocus) else Modifier).testTag(tag)

    Text(
        text = stringResource(R.string.options_backups),
        style = MaterialTheme.typography.titleMedium,
        color = ZumrosColors.TextPrimary,
    )
    Text(
        text = stringResource(R.string.backups_body),
        style = MaterialTheme.typography.bodySmall,
        color = ZumrosColors.TextSecondary,
    )
    backups.forEachIndexed { position, backup ->
        OptionButton(
            text = stringResource(R.string.backups_remove, backupLabel(backup, lineup)),
            onClick = { actions.onRemoveBackup(key, backup) },
            modifier = row(backupTag(position)),
        )
    }
    if (editor.suggestions == null && !full) {
        Text(
            text = stringResource(R.string.backups_suggestions_loading),
            style = MaterialTheme.typography.bodySmall,
            color = ZumrosColors.TextSecondary,
        )
    } else if (suggestions.isNotEmpty()) {
        Text(
            text = stringResource(R.string.backups_suggestions_title),
            style = MaterialTheme.typography.bodySmall,
            color = ZumrosColors.TextSecondary,
        )
        for (suggestion in suggestions) {
            OptionButton(
                text = stringResource(R.string.backups_link, entryLabel(suggestion, lineup)),
                onClick = { actions.onLinkBackup(key, suggestion) },
                modifier = row(suggestionTag(suggestion)),
            )
        }
    }
    if (!full) {
        OptionButton(
            text = stringResource(R.string.backups_type_address),
            onClick = { actions.onStartBackupAddress(key) },
            modifier = row(TAG_BACKUP_ADDRESS),
        )
    } else {
        Text(
            text = stringResource(R.string.backups_full, StreamBackup.MAX_PER_CHANNEL),
            style = MaterialTheme.typography.bodySmall,
            color = ZumrosColors.TextSecondary,
        )
    }
    OptionButton(
        text = stringResource(R.string.action_done),
        onClick = actions::onCloseEditor,
        modifier = row(TAG_EDITOR_CANCEL),
    )
}

@Composable
private fun BackupAddressStep(
    editor: ChannelEditor.BackupAddress,
    channelName: String,
    firstFocus: FocusRequester,
    actions: TvActions,
) {
    Text(
        text = stringResource(R.string.backup_address_title, channelName),
        style = MaterialTheme.typography.bodyLarge,
        color = ZumrosColors.TextSecondary,
    )
    ZumrosTextField(
        value = editor.text,
        onValueChange = actions::onBackupAddressChanged,
        placeholder = "",
        keyboardType = KeyboardType.Uri,
        imeAction = ImeAction.Done,
        onImeAction = actions::onBackupAddressSubmit,
        modifier = Modifier.focusRequester(firstFocus).testTag(TAG_BACKUP_ADDRESS_FIELD),
    )
    val error = editor.error
    Text(
        text = when (error) {
            null -> stringResource(R.string.backup_address_hint)
            BackupAddressError.INVALID -> stringResource(R.string.backup_address_invalid)
            BackupAddressError.CONTAINS_SIGN_IN -> stringResource(R.string.backup_address_sign_in)
            BackupAddressError.FULL -> stringResource(R.string.backups_full, StreamBackup.MAX_PER_CHANNEL)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (error != null) ZumrosColors.Error else ZumrosColors.TextSecondary,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM)) {
        ZumrosButton(
            text = stringResource(R.string.action_save),
            onClick = actions::onBackupAddressSubmit,
            primary = true,
            modifier = Modifier.testTag(TAG_BACKUP_SAVE),
        )
        ZumrosButton(
            text = stringResource(R.string.action_cancel),
            onClick = actions::onCloseEditor,
            modifier = Modifier.testTag(TAG_EDITOR_CANCEL),
        )
    }
}

@Composable
private fun backupLabel(backup: StreamBackup, lineup: Lineup): String = when (backup) {
    is StreamBackup.Entry -> if (lineup.playlist.indexOfKey(backup.key) >= 0) {
        entryLabel(backup.key, lineup)
    } else {
        stringResource(R.string.backups_missing_entry)
    }
    // Only the host: the rest of a typed address can hold a token.
    is StreamBackup.Address -> stringResource(R.string.backups_address, hostOf(backup.url))
}

@Composable
private fun entryLabel(key: String, lineup: Lineup): String {
    val index = lineup.playlist.indexOfKey(key)
    val channel = lineup.playlist.channels[index]
    val number = lineup.numberAt(index)
    val name = channelDisplayName(channel.name, number)
    val group = channel.group
    return if (group != null) {
        stringResource(R.string.backups_entry_in_group, number, name, group)
    } else {
        stringResource(R.string.channel_number_and_name, number, name)
    }
}

private fun hostOf(url: String): String = try {
    URI(url).host.orEmpty()
} catch (e: URISyntaxException) {
    ""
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
const val TAG_OPTION_BACKUPS = "option-backups"
const val TAG_BACKUP_ADDRESS = "backup-address"
const val TAG_BACKUP_ADDRESS_FIELD = "backup-address-field"
const val TAG_BACKUP_SAVE = "backup-save"

fun backupTag(position: Int) = "backup-$position"

fun suggestionTag(key: String) = "backup-suggestion-$key"
