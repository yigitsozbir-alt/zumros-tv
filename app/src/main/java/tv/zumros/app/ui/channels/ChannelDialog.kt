package tv.zumros.app.ui.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.ui.BackupAddressError
import tv.zumros.app.ui.ChannelEditor
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ActionRow
import tv.zumros.app.ui.components.FactRow
import tv.zumros.app.ui.components.KeyPad
import tv.zumros.app.ui.components.PadKey
import tv.zumros.app.ui.components.TypedDisplay
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.components.typedKey
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType
import java.net.URI
import java.net.URISyntaxException

/**
 * A channel's dialog, centred over the dimmed video while the channel panel is away: what can
 * be done with the channel, and the steps those actions open (a new number, backup streams,
 * what is known about it). It takes focus when it opens or changes step; Back closes it. On an
 * upright phone it fills the space under the video.
 *
 * [keyboard] is the on-screen keyboard's insets: the dialog stays above it while an address is typed.
 */
@Composable
internal fun ChannelDialog(editor: ChannelEditor, lineup: Lineup, actions: TvActions, keyboard: WindowInsets) {
    val index = lineup.playlist.indexOfKey(editor.key)
    if (index < 0) return
    val channel = lineup.playlist.channels[index]
    val number = lineup.numberAt(index)
    val name = channelDisplayName(channel.name, number)
    val layout = LocalScreenLayout.current
    val firstFocus = remember { FocusRequester() }
    // Holding OK on a row opens this dialog; the rest of that press must not click the action that now has focus.
    val pressed = remember(editor::class) { HashSet<Key>() }
    val backups = lineup.backupsOf(editor.key)
    val typeNumber: (String) -> Unit = { text -> if (text.length <= MAX_NUMBER_DIGITS) actions.onNumberTextChanged(text) }

    Box(Modifier.fillMaxSize().windowInsetsPadding(keyboard)) {
        if (!layout.compact) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(ZumrosColors.Dim)
                    .pointerInput(actions) { detectTapGestures { actions.onCloseEditor() } },
            )
        }
        val frame = if (layout.compact) {
            Modifier
                .fillMaxSize()
                .blockTouchesBelow()
                .background(ZumrosColors.Background)
                .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical)
        } else {
            Modifier
                .align(Alignment.Center)
                // A phone held sideways is lower than the dialog; it keeps clear of the edges and scrolls.
                .padding(vertical = if (layout.touch) ZumrosDimens.SpaceL else layout.marginVertical)
                .width(ZumrosDimens.DialogWidth)
                .heightIn(max = ZumrosDimens.DialogMaxHeight)
                .enterFrom(offsetY = ZumrosMotion.PanelEnterOffset)
                .blockTouchesBelow()
                .background(ZumrosColors.Dialog, ZumrosShapes.Panel)
                .padding(ZumrosDimens.DialogPadding)
        }
        Column(
            modifier = frame
                .testTag(TAG_CHANNEL_EDITOR)
                .onPreviewKeyEvent { event ->
                    swallowUnpressedOk(event, pressed) ||
                        // A remote with digit keys, or a keyboard, types the number too.
                        editor is ChannelEditor.Numbering && typedKey(
                            event = event,
                            accepts = Char::isDigit,
                            onCharacter = { typeNumber(editor.text + it) },
                            onDelete = { typeNumber(editor.text.dropLast(1)) },
                        )
                },
        ) {
            Text(
                text = stringResource(R.string.channel_number_and_name, number, name),
                style = ZumrosType.Title,
                color = ZumrosColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = ZumrosDimens.SpaceM)
                    .padding(bottom = ZumrosDimens.SpaceS)
                    .semantics { heading() },
            )
            Column(
                modifier = Modifier
                    // Four backups and their suggestions can be taller than the screen; focus scrolls them into view.
                    .verticalScroll(rememberScrollState())
                    // Room for the focused row's slight growth at the top and bottom of the list.
                    .padding(vertical = ZumrosDimens.SpaceXs),
                verticalArrangement = Arrangement.spacedBy(ZumrosDimens.ActionRowGap),
            ) {
                when (editor) {
                    is ChannelEditor.Options -> OptionsStep(editor.key, lineup, index, firstFocus, actions)
                    is ChannelEditor.Numbering -> NumberingStep(editor, name, firstFocus, typeNumber, actions)
                    is ChannelEditor.ConfirmReset -> ResetStep(firstFocus, actions)
                    is ChannelEditor.Backups -> BackupsStep(editor, lineup, backups, firstFocus, actions)
                    is ChannelEditor.BackupAddress -> BackupAddressStep(editor, name, firstFocus, actions)
                    is ChannelEditor.Info -> InfoStep(channel, number, name, lineup, index, backups.size, firstFocus, actions)
                    is ChannelEditor.Moving -> Unit
                }
            }
        }
    }
    // Linking or removing a backup removes the row that had focus, so focus starts again at the top.
    val focusKey: Any? = if (editor is ChannelEditor.Backups) backups to editor.suggestions else null
    LaunchedEffect(editor::class, focusKey) { requestSafely(firstFocus) }
}

/** Lets an OK release or repeat through only if its first press happened inside the dialog. */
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
    DialogAction(
        text = stringResource(if (favorite) R.string.options_remove_favorite else R.string.options_add_favorite),
        onClick = { actions.onToggleFavorite(key) },
        modifier = Modifier.focusRequester(firstFocus).testTag(TAG_OPTION_FAVORITE),
    )
    DialogAction(
        text = stringResource(if (hidden) R.string.options_show else R.string.options_hide),
        onClick = { actions.onToggleHidden(key) },
        modifier = Modifier.testTag(TAG_OPTION_HIDE),
    )
    DialogAction(
        text = stringResource(R.string.options_move),
        onClick = { actions.onStartMove(key) },
        modifier = Modifier.testTag(TAG_OPTION_MOVE),
    )
    DialogAction(
        text = stringResource(R.string.options_number),
        onClick = { actions.onStartNumbering(key) },
        modifier = Modifier.testTag(TAG_OPTION_NUMBER),
    )
    DialogAction(
        text = stringResource(R.string.options_backups),
        onClick = { actions.onOpenBackups(key) },
        modifier = Modifier.testTag(TAG_OPTION_BACKUPS),
    )
    DialogAction(
        text = stringResource(R.string.options_info),
        onClick = { actions.onShowChannelInfo(key) },
        modifier = Modifier.testTag(TAG_OPTION_INFO),
    )
    if (lineup.customNumbering) {
        DialogAction(
            text = stringResource(R.string.options_reset),
            onClick = { actions.onResetNumberingRequested(key) },
            modifier = Modifier.testTag(TAG_OPTION_RESET),
        )
    }
    DialogAction(
        text = stringResource(R.string.action_cancel),
        onClick = actions::onCloseEditor,
        modifier = Modifier.testTag(TAG_EDITOR_CANCEL),
    )
}

/**
 * A new number from the dialog's own number pad: the remote types it without the system
 * keyboard covering the screen, and a finger can tap the same keys.
 */
@Composable
private fun NumberingStep(
    editor: ChannelEditor.Numbering,
    channelName: String,
    firstFocus: FocusRequester,
    typeNumber: (String) -> Unit,
    actions: TvActions,
) {
    val save = stringResource(R.string.action_save)
    val delete = stringResource(R.string.key_delete)
    val keys = remember(save, delete) {
        listOf("123", "456", "789").map { row -> row.map { PadKey(id = it.toString(), label = it.toString()) } } + listOf(
            listOf(
                PadKey(id = KEY_NUMBER_DELETE, icon = R.drawable.ic_backspace, description = delete),
                PadKey(id = "0", label = "0"),
                PadKey(id = KEY_NUMBER_SAVE, label = save, primary = true),
            ),
        )
    }
    StepText(stringResource(R.string.number_title, channelName), secondary = true)
    TypedDisplay(
        text = editor.text,
        placeholder = stringResource(R.string.number_placeholder),
        description = stringResource(R.string.number_description, editor.text),
        modifier = Modifier.testTag(TAG_NUMBER_FIELD),
    )
    Text(
        text = if (editor.invalid) {
            stringResource(R.string.number_invalid, Lineup.MAX_NUMBER)
        } else {
            stringResource(R.string.number_hint)
        },
        style = ZumrosType.Caption,
        color = if (editor.invalid) ZumrosColors.Error else ZumrosColors.TextSecondary,
        modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM).testTag(TAG_NUMBER_HINT),
    )
    KeyPad(
        rows = keys,
        onKey = { pressed ->
            when (pressed.id) {
                KEY_NUMBER_DELETE -> typeNumber(editor.text.dropLast(1))
                KEY_NUMBER_SAVE -> actions.onNumberSubmit()
                else -> typeNumber(editor.text + pressed.id)
            }
        },
        keyHeight = ZumrosDimens.ActionRowHeight,
        stretch = true,
        firstKeyFocus = firstFocus,
        modifier = Modifier.testTag(TAG_NUMBER_PAD),
    )
    DialogAction(
        text = stringResource(R.string.action_cancel),
        onClick = actions::onCloseEditor,
        modifier = Modifier.testTag(TAG_EDITOR_CANCEL),
    )
}

@Composable
private fun ResetStep(firstFocus: FocusRequester, actions: TvActions) {
    StepText(stringResource(R.string.reset_title), heading = true)
    StepText(stringResource(R.string.reset_body), secondary = true)
    Row(
        modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        // Cancel first: this replaces every custom number at once.
        ZumrosButton(
            text = stringResource(R.string.action_cancel),
            onClick = actions::onCloseEditor,
            modifier = Modifier.weight(1f).focusRequester(firstFocus).testTag(TAG_EDITOR_CANCEL),
        )
        ZumrosButton(
            text = stringResource(R.string.reset_confirm),
            onClick = actions::onResetNumberingConfirmed,
            modifier = Modifier.weight(1f).testTag(TAG_RESET_CONFIRM),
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

    StepText(stringResource(R.string.options_backups), heading = true)
    StepText(stringResource(R.string.backups_body), secondary = true, small = true)
    backups.forEachIndexed { position, backup ->
        DialogAction(
            text = stringResource(R.string.backups_remove, backupLabel(backup, lineup)),
            onClick = { actions.onRemoveBackup(key, backup) },
            modifier = row(backupTag(position)),
        )
    }
    if (editor.suggestions == null && !full) {
        StepText(stringResource(R.string.backups_suggestions_loading), secondary = true, small = true)
    } else if (suggestions.isNotEmpty()) {
        StepText(stringResource(R.string.backups_suggestions_title), secondary = true, small = true)
        for (suggestion in suggestions) {
            DialogAction(
                text = stringResource(R.string.backups_link, entryLabel(suggestion, lineup)),
                onClick = { actions.onLinkBackup(key, suggestion) },
                modifier = row(suggestionTag(suggestion)),
            )
        }
    }
    if (!full) {
        DialogAction(
            text = stringResource(R.string.backups_type_address),
            onClick = { actions.onStartBackupAddress(key) },
            modifier = row(TAG_BACKUP_ADDRESS),
        )
    } else {
        StepText(stringResource(R.string.backups_full, StreamBackup.MAX_PER_CHANNEL), secondary = true, small = true)
    }
    DialogAction(
        text = stringResource(R.string.action_done),
        onClick = actions::onCloseEditor,
        modifier = row(TAG_EDITOR_CANCEL),
    )
}

/** An address has too many signs for a key grid of its own; here the system keyboard types it. */
@Composable
private fun BackupAddressStep(
    editor: ChannelEditor.BackupAddress,
    channelName: String,
    firstFocus: FocusRequester,
    actions: TvActions,
) {
    StepText(stringResource(R.string.backup_address_title, channelName), secondary = true)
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
        style = ZumrosType.Caption,
        color = if (error != null) ZumrosColors.Error else ZumrosColors.TextSecondary,
        modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceM),
    )
    Row(
        modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        ZumrosButton(
            text = stringResource(R.string.action_save),
            onClick = actions::onBackupAddressSubmit,
            primary = true,
            modifier = Modifier.weight(1f).testTag(TAG_BACKUP_SAVE),
        )
        ZumrosButton(
            text = stringResource(R.string.action_cancel),
            onClick = actions::onCloseEditor,
            modifier = Modifier.weight(1f).testTag(TAG_EDITOR_CANCEL),
        )
    }
}

/**
 * What the app knows about the channel, and only that: nothing here is guessed, and the
 * stream's address, which can carry a sign-in, is never shown.
 */
@Composable
private fun InfoStep(
    channel: Channel,
    number: Int,
    name: String,
    lineup: Lineup,
    index: Int,
    backups: Int,
    firstFocus: FocusRequester,
    actions: TvActions,
) {
    val yes = stringResource(R.string.info_yes)
    val no = stringResource(R.string.info_no)
    val unknown = stringResource(R.string.info_unknown)
    Column(Modifier.padding(horizontal = ZumrosDimens.SpaceM).testTag(TAG_CHANNEL_INFO)) {
        FactRow(stringResource(R.string.info_number), number.toString())
        FactRow(stringResource(R.string.info_name), name)
        FactRow(stringResource(R.string.info_category), channel.group ?: unknown)
        FactRow(stringResource(R.string.info_favorite), if (lineup.isFavorite(index)) yes else no)
        FactRow(stringResource(R.string.info_hidden), if (lineup.isHidden(index)) yes else no)
        FactRow(
            stringResource(R.string.info_backups),
            if (backups == 0) stringResource(R.string.info_backups_none) else backups.toString(),
        )
        FactRow(stringResource(R.string.info_guide_id), channel.tvgId ?: unknown)
        if (channel.drmProtected) FactRow(stringResource(R.string.info_protection), stringResource(R.string.info_protected))
    }
    DialogAction(
        text = stringResource(R.string.action_close),
        onClick = actions::onCloseEditor,
        modifier = Modifier.focusRequester(firstFocus).testTag(TAG_EDITOR_CANCEL),
    )
}

/** One action of the dialog, in the larger label the owner's reference gives a dialog's actions. */
@Composable
private fun DialogAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ActionRow(text = text, onClick = onClick, modifier = modifier, style = ZumrosType.Menu)
}

/** A line of a step's own text, set in from the dialog's edge like its title. */
@Composable
private fun StepText(text: String, heading: Boolean = false, secondary: Boolean = false, small: Boolean = false) {
    Text(
        text = text,
        style = when {
            heading -> ZumrosType.Heading
            small -> ZumrosType.Caption
            else -> ZumrosType.Body
        },
        color = if (secondary) ZumrosColors.TextSecondary else ZumrosColors.TextPrimary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = ZumrosDimens.SpaceM),
    )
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

private val MAX_NUMBER_DIGITS = Lineup.MAX_NUMBER.toString().length

const val KEY_NUMBER_DELETE = "delete"
const val KEY_NUMBER_SAVE = "save"

const val TAG_CHANNEL_EDITOR = "channel-editor"
const val TAG_CHANNEL_INFO = "channel-info"
const val TAG_OPTION_FAVORITE = "option-favorite"
const val TAG_OPTION_HIDE = "option-hide"
const val TAG_OPTION_MOVE = "option-move"
const val TAG_OPTION_NUMBER = "option-number"
const val TAG_OPTION_RESET = "option-reset"
const val TAG_OPTION_BACKUPS = "option-backups"
const val TAG_OPTION_INFO = "option-info"
const val TAG_EDITOR_CANCEL = "editor-cancel"
const val TAG_NUMBER_FIELD = "number-field"
const val TAG_NUMBER_HINT = "number-hint"
const val TAG_NUMBER_PAD = "number-pad"
const val TAG_RESET_CONFIRM = "reset-confirm"
const val TAG_BACKUP_ADDRESS = "backup-address"
const val TAG_BACKUP_ADDRESS_FIELD = "backup-address-field"
const val TAG_BACKUP_SAVE = "backup-save"

fun backupTag(position: Int) = "backup-$position"

fun suggestionTag(key: String) = "backup-suggestion-$key"
