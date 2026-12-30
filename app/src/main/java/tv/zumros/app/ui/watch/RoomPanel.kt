package tv.zumros.app.ui.watch

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import tv.zumros.app.R
import tv.zumros.app.core.speech.DictationProblem
import tv.zumros.app.core.speech.Spoken
import tv.zumros.app.core.speech.SpokenPhase
import tv.zumros.app.core.watch.ChatLine
import tv.zumros.app.core.watch.LineState
import tv.zumros.app.core.watch.LiveStatus
import tv.zumros.app.core.watch.MESSAGE_MAX
import tv.zumros.app.core.watch.REACTIONS
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomPlace
import tv.zumros.app.core.watch.typedInto
import tv.zumros.app.ui.channels.LETTER_ROWS
import tv.zumros.app.ui.components.ActionRow
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.IconAction
import tv.zumros.app.ui.components.KeyPad
import tv.zumros.app.ui.components.PadKey
import tv.zumros.app.ui.components.TypedDisplay
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosIcon
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.components.typedKey
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * The room this device is in, floating at the right of a picture that plays on undimmed: who is
 * here, what is said, a reaction in one press, and a message in ready words, spoken or typed.
 */
@Composable
internal fun RoomPanel(page: WatchPage.InRoom, room: Room, state: WatchUiState, actions: WatchActions) {
    val focus = remember { PanelFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .padding(horizontal = ZumrosDimens.FloatingInsetHorizontal, vertical = ZumrosDimens.FloatingInsetVertical),
    ) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .width(ZumrosDimens.RoomPanelWidth)
                .fillMaxHeight()
                .enterFrom(offsetX = ZumrosMotion.PanelEnterOffset)
                .background(ZumrosColors.Panel, ZumrosShapes.Panel)
                .padding(ZumrosDimens.PanelPadding)
                .testTag(TAG_ROOM_PANEL)
                .onFocusChanged { focus.held = it.hasFocus },
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            when (page) {
                WatchPage.Room -> Talk(room, state, actions, focus)
                WatchPage.Phrases -> Phrases(state, actions)
                is WatchPage.Typing -> Typing(page, state, actions)
                is WatchPage.Speaking -> Speaking(state, actions, focus)
                WatchPage.People -> People(room, state, actions, focus)
                WatchPage.Leaving -> Leaving(state, actions)
            }
        }
    }
}

/** Whether anything in the panel has focus. */
private class PanelFocus {
    var held = false
}

/**
 * [first] has focus when a page opens, and again when a change of [rows] took the focused row
 * away. A row that still has focus keeps it, whatever comes or goes around it.
 */
@Composable
private fun KeepFocus(first: FocusRequester, panel: PanelFocus, rows: Any?) {
    LaunchedEffect(Unit) { requestSafely(first) }
    LaunchedEffect(rows) {
        withFrameNanos {}
        if (!panel.held) requestSafely(first)
    }
}

// --- The room itself ---

@Composable
private fun ColumnScope.Talk(room: Room, state: WatchUiState, actions: WatchActions, focus: PanelFocus) {
    val firstFocus = remember { FocusRequester() }
    // Back in step with the room is the first thing to offer whoever is out of it.
    val apart = room.channel != null && (state.place == RoomPlace.APART || state.place == RoomPlace.ADRIFT)
    Row(
        Modifier.fillMaxWidth().heightIn(min = ZumrosDimens.RoomHeaderHeight),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        PanelTitle(room.name, roomStatus(room, state), Modifier.weight(1f))
        IconAction(
            icon = R.drawable.ic_seats,
            label = stringResource(R.string.watch_people_title),
            onClick = { actions.onOpenPage(WatchPage.People) },
            modifier = Modifier.testTag(TAG_ROOM_PEOPLE),
        )
    }
    if (apart) {
        ActionRow(
            text = stringResource(R.string.watch_return, requireNotNull(room.channel).name),
            onClick = actions::onReturnToRoom,
            contentColor = ZumrosColors.Accent,
            modifier = Modifier.focusRequester(firstFocus).testTag(TAG_ROOM_RETURN),
        )
    }
    Seats(room, ZumrosDimens.SeatSize)
    Chat(room, state, onOpen = { actions.onOpenPage(WatchPage.Phrases) }, modifier = Modifier.weight(1f))
    if (state.slow) {
        Text(stringResource(R.string.watch_slow), style = ZumrosType.Caption, color = ZumrosColors.TextSecondary)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.ReactionKeyGap)) {
        REACTIONS.forEach { emoji ->
            val label = stringResource(R.string.watch_react, emoji)
            FocusCard(
                onClick = { actions.onReact(emoji) },
                container = ZumrosColors.SurfaceRaised,
                modifier = Modifier
                    .weight(1f)
                    .height(ZumrosDimens.ReactionKeyHeight)
                    .then(if (!apart && emoji == state.lastReaction) Modifier.focusRequester(firstFocus) else Modifier)
                    .semantics { contentDescription = label }
                    .testTag(reactionTag(emoji)),
            ) {
                Text(emoji, style = ZumrosType.Menu, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
    BesideSpeaking(state, actions) { modifier ->
        ActionRow(
            text = stringResource(R.string.watch_write),
            onClick = { actions.onOpenPage(WatchPage.Phrases) },
            modifier = modifier.testTag(TAG_ROOM_WRITE),
        )
    }
    // The last reaction changes with every press; focus must not run after it.
    KeepFocus(firstFocus, focus, rows = apart)
}

@Composable
private fun PanelTitle(title: String, line: String?, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = ZumrosDimens.SpaceXs)) {
        Text(
            text = title,
            style = ZumrosType.Title,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (line != null) {
            Text(
                text = line,
                style = ZumrosType.Caption,
                color = ZumrosColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(TAG_ROOM_STATUS),
            )
        }
    }
}

@Composable
private fun roomStatus(room: Room, state: WatchUiState): String = when (state.status) {
    LiveStatus.CONNECTING -> stringResource(R.string.watch_connecting)
    LiveStatus.LOST -> stringResource(R.string.watch_lost)
    LiveStatus.OPEN, LiveStatus.ENDED -> stringResource(
        R.string.watch_status_line,
        stringResource(R.string.watch_people, room.members.count { it.online }),
        if (room.channel == null) stringResource(R.string.watch_room_no_channel) else placeText(state.place),
    )
}

@Composable
internal fun placeText(place: RoomPlace): String = stringResource(
    when (place) {
        RoomPlace.TOGETHER -> R.string.watch_place_together
        RoomPlace.OPENING -> R.string.watch_place_opening
        RoomPlace.MOVING -> R.string.watch_place_moving
        RoomPlace.APART -> R.string.watch_place_apart
        RoomPlace.ADRIFT -> R.string.watch_place_adrift
        RoomPlace.MISSING -> R.string.watch_place_missing
    },
)

/**
 * The newest line at the bottom. With focus on it, messages are shown whole and Up and Down walk
 * through older lines and leave it at either end; OK writes.
 */
@Composable
private fun Chat(room: Room, state: WatchUiState, onOpen: () -> Unit, modifier: Modifier) {
    val newestFirst = remember(state.lines) { state.lines.asReversed() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    // Older lines are being read: a new one must not take them off the screen.
    var reading by remember { mutableStateOf(false) }
    val label = stringResource(R.string.watch_chat)
    FocusCard(
        onClick = onOpen,
        container = ZumrosColors.Transparent,
        focusedContainer = ZumrosColors.Card,
        focusedScale = 1f,
        modifier = modifier
            .fillMaxWidth()
            .testTag(TAG_ROOM_CHAT)
            .semantics { contentDescription = label }
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) reading = false
            }
            .onPreviewKeyEvent { event ->
                // Drawn from the bottom, so older lines are "forward".
                val older = event.key == Key.DirectionUp && list.canScrollForward
                val newer = event.key == Key.DirectionDown && list.canScrollBackward
                if (older || newer) {
                    if (event.type == KeyEventType.KeyDown) {
                        val step = list.layoutInfo.viewportSize.height * CHAT_STEP
                        scope.launch {
                            list.scrollBy(if (older) step else -step)
                            reading = list.canScrollBackward
                        }
                    }
                    true
                } else {
                    false
                }
            },
    ) {
        if (newestFirst.isEmpty()) {
            Text(
                text = stringResource(R.string.watch_chat_empty),
                style = ZumrosType.Body,
                color = ZumrosColors.TextSecondary,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        LazyColumn(
            state = list,
            reverseLayout = true,
            userScrollEnabled = false,
            modifier = Modifier.fillMaxSize().padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceXs),
        ) {
            itemsIndexed(newestFirst, key = { _, line -> line.id }, contentType = { _, _ -> "line" }) { index, line ->
                Line(line, room, you = state.you, named = newestFirst.getOrNull(index + 1)?.userId != line.userId, whole = focused)
            }
        }
    }
    LaunchedEffect(newestFirst.firstOrNull()?.id, reading) { if (!reading) list.scrollToItem(0) }
}

/** What one person says in a row carries the name once. */
@Composable
private fun Line(line: ChatLine, room: Room, you: String?, named: Boolean, whole: Boolean) {
    val mine = line.userId == you
    Column(Modifier.fillMaxWidth().padding(top = if (named) ZumrosDimens.SpaceS else ZumrosDimens.SpaceXs)) {
        if (named) {
            Text(
                text = if (mine) stringResource(R.string.watch_you) else room.nameOf(line.userId) ?: stringResource(R.string.watch_gone_member),
                style = ZumrosType.Caption,
                color = if (mine) ZumrosColors.Accent else ZumrosColors.AccentSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = line.text,
            style = ZumrosType.Body,
            color = if (line.state == LineState.SENT) ZumrosColors.TextPrimary else ZumrosColors.TextSecondary,
            maxLines = if (whole) Int.MAX_VALUE else LINE_MAX_ROWS,
            overflow = TextOverflow.Ellipsis,
        )
        val problem = when (line.state) {
            LineState.SENT, LineState.SENDING -> null
            LineState.REFUSED -> R.string.watch_line_refused
            LineState.TOO_FAST -> R.string.watch_line_too_fast
            LineState.FAILED -> R.string.watch_line_failed
        }
        if (problem != null) Text(stringResource(problem), style = ZumrosType.Caption, color = ZumrosColors.Error)
    }
}

// --- Writing ---

/** Whoever watches on a TV speaks rather than types, so that comes first, and [other] beside it. */
@Composable
private fun BesideSpeaking(state: WatchUiState, actions: WatchActions, other: @Composable (Modifier) -> Unit) {
    if (!state.canSpeak) return other(Modifier)
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        ActionRow(
            text = stringResource(R.string.watch_speak),
            onClick = actions::onSpeak,
            icon = R.drawable.ic_mic,
            contentColor = ZumrosColors.Accent,
            modifier = Modifier.weight(1f).testTag(TAG_ROOM_SPEAK),
        )
        other(Modifier.weight(1f))
    }
}

@Composable
private fun Phrases(state: WatchUiState, actions: WatchActions) {
    val firstFocus = remember { FocusRequester() }
    val keyboardFocus = remember { FocusRequester() }
    PanelTitle(stringResource(R.string.watch_write), state.room?.name)
    stringArrayResource(R.array.watch_phrases).forEachIndexed { index, phrase ->
        ActionRow(
            text = phrase,
            onClick = { actions.onSay(phrase) },
            modifier = (if (index == 0) Modifier.focusRequester(firstFocus) else Modifier).testTag(phraseTag(index)),
        )
    }
    BesideSpeaking(state, actions) { modifier ->
        ActionRow(
            text = stringResource(if (state.canSpeak) R.string.watch_keyboard else R.string.watch_write_keyboard),
            onClick = { actions.onOpenPage(WatchPage.Typing(state.draft)) },
            contentColor = ZumrosColors.Accent,
            modifier = modifier.focusRequester(keyboardFocus).testTag(TAG_ROOM_KEYBOARD),
        )
    }
    LaunchedEffect(Unit) { requestSafely(if (state.draft.isEmpty()) firstFocus else keyboardFocus) }
}

@Composable
private fun Typing(page: WatchPage.Typing, state: WatchUiState, actions: WatchActions) {
    val firstFocus = remember { FocusRequester() }
    val write: (String) -> Unit = { text -> if (text.length <= MESSAGE_MAX) actions.onOpenPage(WatchPage.Typing(text)) }
    val keys = messageKeys(
        space = stringResource(R.string.key_space),
        delete = stringResource(R.string.key_delete),
        send = stringResource(R.string.watch_send),
        speak = if (state.canSpeak) stringResource(R.string.watch_speak) else null,
    )
    val label = stringResource(R.string.watch_write)
    Column(
        Modifier.onPreviewKeyEvent { event ->
            typedKey(
                event = event,
                accepts = { true },
                onCharacter = { write(page.text + it) },
                onDelete = { write(page.text.dropLast(1)) },
            )
        },
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        TypedDisplay(
            text = page.text,
            placeholder = stringResource(R.string.watch_write_placeholder),
            description = label,
            modifier = Modifier.testTag(TAG_ROOM_TYPED),
        )
        KeyPad(
            rows = keys,
            stretch = true,
            keyHeight = ZumrosDimens.MessageKeyHeight,
            firstKeyFocus = firstFocus,
            onKey = { key ->
                when (key.id) {
                    KEY_SPACE -> write(page.text + " ")
                    KEY_DELETE -> write(page.text.dropLast(1))
                    KEY_SEND -> actions.onSay(page.text)
                    KEY_SPEAK -> actions.onSpeak()
                    else -> write(typedInto(page.text, key.id))
                }
            },
        )
    }
    LaunchedEffect(Unit) { requestSafely(firstFocus) }
}

/** [speak] names the key that goes on by voice; null where the device has no speech service. */
private fun messageKeys(space: String, delete: String, send: String, speak: String?): List<List<PadKey>> =
    (LETTER_ROWS + PUNCTUATION).map { row -> row.map { PadKey(id = it.toString(), label = it.toString()) } } + listOf(
        listOfNotNull(
            speak?.let { PadKey(id = KEY_SPEAK, icon = R.drawable.ic_mic, description = it, primary = true) },
            PadKey(id = KEY_SPACE, label = space, span = if (speak == null) 3 else 2),
            PadKey(id = KEY_DELETE, icon = R.drawable.ic_backspace, span = 2, description = delete),
            PadKey(id = KEY_SEND, label = send, span = 2, primary = true),
        ),
    )

/**
 * The words appear as they are said, whole and large enough to read from the sofa; nothing is
 * sent before the viewer has seen it and says so.
 */
@Composable
private fun ColumnScope.Speaking(state: WatchUiState, actions: WatchActions, focus: PanelFocus) {
    val spoken = state.spoken
    val firstFocus = remember { FocusRequester() }
    PanelTitle(
        stringResource(R.string.watch_speak),
        when (spoken.phase) {
            SpokenPhase.ASKING -> stringResource(R.string.watch_speak_asking)
            SpokenPhase.OPENING -> stringResource(R.string.watch_speak_opening)
            SpokenPhase.LISTENING -> stringResource(R.string.watch_speak_listening)
            SpokenPhase.WRITING -> stringResource(R.string.watch_speak_writing)
            SpokenPhase.HEARD -> stringResource(R.string.watch_speak_heard)
            SpokenPhase.OFF, SpokenPhase.FAILED -> null
        },
    )
    SpokenText(spoken, Modifier.weight(1f))
    OwnPresses(rows = if (spoken.phase.open) SpokenPhase.LISTENING else spoken.phase) {
        when (spoken.phase) {
            SpokenPhase.HEARD -> {
                ActionRow(
                    text = stringResource(R.string.watch_send),
                    onClick = { actions.onSay(spoken.text) },
                    contentColor = ZumrosColors.Accent,
                    modifier = Modifier.focusRequester(firstFocus).testTag(TAG_ROOM_SPOKEN_SEND),
                )
                ActionRow(
                    text = stringResource(R.string.watch_speak_again),
                    onClick = actions::onSpeak,
                    icon = R.drawable.ic_mic,
                    modifier = Modifier.testTag(TAG_ROOM_SPEAK),
                )
                EditSpoken(state, R.string.watch_speak_edit, actions)
            }
            SpokenPhase.FAILED -> {
                ActionRow(
                    text = stringResource(R.string.watch_speak_retry),
                    onClick = actions::onSpeak,
                    icon = R.drawable.ic_mic,
                    modifier = Modifier.focusRequester(firstFocus).testTag(TAG_ROOM_SPEAK),
                )
                EditSpoken(state, R.string.watch_write_keyboard, actions)
            }
            SpokenPhase.ASKING, SpokenPhase.OFF -> ActionRow(
                text = stringResource(R.string.watch_cancel),
                onClick = actions::onWatchBack,
                modifier = Modifier.focusRequester(firstFocus).testTag(TAG_ROOM_SPEAK_CANCEL),
            )
            SpokenPhase.OPENING, SpokenPhase.LISTENING, SpokenPhase.WRITING -> ActionRow(
                text = stringResource(R.string.watch_speak_done),
                onClick = actions::onSpoken,
                modifier = Modifier.focusRequester(firstFocus).testTag(TAG_ROOM_SPOKEN_DONE),
            )
        }
    }
    KeepFocus(firstFocus, focus, rows = spoken.phase)
}

/**
 * [rows] that change by themselves, perhaps while OK is held. That press was for the row that has
 * gone: the one that comes up in its place gets neither the repeats nor the release, which would
 * press it.
 */
@Composable
private fun OwnPresses(rows: Any, content: @Composable ColumnScope.() -> Unit) {
    val press = remember { Press() }
    Column(
        Modifier.onPreviewKeyEvent { event ->
            if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) press.on = rows
            val own = press.on == rows
            if (event.type == KeyEventType.KeyUp) press.on = null
            !own
        },
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        content = content,
    )
}

/** The rows that saw OK go down. */
private class Press {
    var on: Any? = null
}

@Composable
private fun EditSpoken(state: WatchUiState, @StringRes label: Int, actions: WatchActions) {
    ActionRow(
        text = stringResource(label),
        onClick = { actions.onOpenPage(WatchPage.Typing(state.forKeyboard)) },
        modifier = Modifier.testTag(TAG_ROOM_KEYBOARD),
    )
}

@Composable
private fun SpokenText(spoken: Spoken, modifier: Modifier) {
    val scroll = rememberScrollState()
    val listening = spoken.phase == SpokenPhase.LISTENING
    val label = stringResource(R.string.watch_speak_text)
    Box(
        modifier
            .fillMaxWidth()
            .border(ZumrosDimens.BorderThin, if (listening) ZumrosColors.Accent else ZumrosColors.Outline, ZumrosShapes.Card)
            .background(ZumrosColors.SurfaceRaised, ZumrosShapes.Card)
            .padding(ZumrosDimens.SpaceM)
            .semantics { contentDescription = label },
    ) {
        val problem = spoken.problem
        when {
            problem != null -> Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
                Text(
                    text = stringResource(problemText(problem)),
                    style = ZumrosType.Body,
                    color = ZumrosColors.TextPrimary,
                    modifier = Modifier.testTag(TAG_ROOM_SPOKEN_PROBLEM),
                )
                spoken.code?.let { code ->
                    Text(text = stringResource(R.string.watch_speak_code, code), style = ZumrosType.Caption, color = ZumrosColors.TextSecondary)
                }
            }
            spoken.text.isEmpty() -> ZumrosIcon(
                R.drawable.ic_mic,
                modifier = Modifier.align(Alignment.Center),
                size = ZumrosDimens.SpaceXl,
                tint = if (listening) ZumrosColors.Accent else ZumrosColors.TextSecondary,
            )
            spoken.phase == SpokenPhase.HEARD -> WholeText(spoken.text, Modifier.testTag(TAG_ROOM_SPOKEN))
            else -> Text(
                text = spoken.text,
                style = ZumrosType.Title,
                color = ZumrosColors.TextPrimary,
                modifier = Modifier.verticalScroll(scroll).testTag(TAG_ROOM_SPOKEN),
            )
        }
    }
    // The words being said now are the ones to see.
    LaunchedEffect(scroll) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
}

/** A message is read before it is sent, so all of it shows, in the largest letters it fits in. */
@Composable
private fun WholeText(text: String, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = constraints.copy(minWidth = 0, minHeight = 0)
        val style = remember(text, room, measurer) {
            ReadingStyles.firstOrNull { !measurer.measure(text, it, constraints = room).hasVisualOverflow } ?: ReadingStyles.last()
        }
        Text(text = text, style = style, color = ZumrosColors.TextPrimary, overflow = TextOverflow.Ellipsis, modifier = modifier)
    }
}

private val ReadingStyles = listOf(ZumrosType.Title, ZumrosType.Menu, ZumrosType.Label, ZumrosType.Caption)

private fun problemText(problem: DictationProblem): Int = when (problem) {
    DictationProblem.NOT_ALLOWED -> R.string.watch_speak_not_allowed
    DictationProblem.NOTHING_HEARD -> R.string.watch_speak_nothing_heard
    DictationProblem.OFFLINE -> R.string.watch_speak_offline
    DictationProblem.NOT_WORKING -> R.string.watch_speak_not_working
}

// --- Who is here, and the way out ---

@Composable
private fun People(room: Room, state: WatchUiState, actions: WatchActions, focus: PanelFocus) {
    val firstFocus = remember { FocusRequester() }
    val here = room.members.map { it.userId }.toSet() + room.invited.map { it.userId }
    val free = Room.SEATS - room.members.size - room.invited.size
    // Only the owner may invite.
    val toInvite = if (state.isOwner && free > 0) state.friends.filterNot { it.userId in here } else emptyList()
    PanelTitle(stringResource(R.string.watch_people_title), stringResource(R.string.watch_seats_left, free.coerceAtLeast(0)))
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = ZumrosDimens.SpaceXs),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.ActionRowGap),
    ) {
        room.members.forEach { member ->
            PersonRow(
                name = member.name,
                shownAs = if (member.userId == state.you) stringResource(R.string.watch_you) else member.name,
                note = stringResource(
                    when {
                        member.owner -> R.string.watch_person_owner
                        member.online -> R.string.watch_person_here
                        else -> R.string.watch_person_away
                    },
                ),
                lit = member.online,
            )
        }
        room.invited.forEach { PersonRow(it.name, stringResource(R.string.watch_person_invited), lit = false) }
        toInvite.forEachIndexed { index, friend ->
            ActionRow(
                text = stringResource(R.string.watch_invite_friend, friend.name),
                onClick = { actions.onInvite(friend) },
                contentColor = ZumrosColors.Accent,
                modifier = (if (index == 0) Modifier.focusRequester(firstFocus) else Modifier).testTag(inviteTag(friend.userId)),
            )
        }
        WatchErrorLine(state.error)
        ActionRow(
            text = stringResource(if (state.isOwner) R.string.watch_close_room else R.string.watch_leave),
            onClick = { actions.onOpenPage(WatchPage.Leaving) },
            modifier = (if (toInvite.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier).testTag(TAG_ROOM_LEAVE),
        )
    }
    KeepFocus(firstFocus, focus, rows = toInvite)
}

@Composable
private fun PersonRow(name: String, note: String, lit: Boolean, shownAs: String = name) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ZumrosDimens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        Letter(name, ZumrosDimens.SeatSizeSmall, lit)
        Text(
            text = shownAs,
            style = ZumrosType.Label,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(note, style = ZumrosType.Caption, color = ZumrosColors.TextSecondary, maxLines = 1)
    }
}

@Composable
private fun Leaving(state: WatchUiState, actions: WatchActions) {
    val firstFocus = remember { FocusRequester() }
    val owner = state.isOwner
    PanelTitle(stringResource(if (owner) R.string.watch_close_title else R.string.watch_leave_title), line = null)
    Text(
        text = stringResource(if (owner) R.string.watch_close_body else R.string.watch_leave_body),
        style = ZumrosType.Body,
        color = ZumrosColors.TextSecondary,
        modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceXs),
    )
    WatchErrorLine(state.error)
    ZumrosButton(
        text = stringResource(R.string.watch_cancel),
        onClick = actions::onWatchBack,
        modifier = Modifier.fillMaxWidth().focusRequester(firstFocus).testTag(TAG_ROOM_STAY),
    )
    ZumrosButton(
        text = stringResource(if (owner) R.string.watch_close_room else R.string.watch_leave),
        onClick = actions::onLeaveRoom,
        loading = state.busy,
        modifier = Modifier.fillMaxWidth().testTag(TAG_ROOM_LEAVE_NOW),
    )
    LaunchedEffect(Unit) { requestSafely(firstFocus) }
}

/** The server takes messages up to this long. */
private const val LINE_MAX_ROWS = 4

/** How much of the chat's height one press of Up or Down moves. */
private const val CHAT_STEP = 0.5f
private const val PUNCTUATION = ".,?!:)'"
private const val KEY_SPACE = "space"
private const val KEY_DELETE = "delete"
private const val KEY_SEND = "send"
private const val KEY_SPEAK = "speak"

internal fun reactionTag(emoji: String) = "reaction:$emoji"
internal fun phraseTag(index: Int) = "phrase:$index"
internal fun inviteTag(userId: String) = "invite:$userId"

const val TAG_ROOM_PANEL = "room-panel"
const val TAG_ROOM_STATUS = "room-status"
const val TAG_ROOM_PEOPLE = "room-people"
const val TAG_ROOM_RETURN = "room-return"
const val TAG_ROOM_CHAT = "room-chat"
const val TAG_ROOM_WRITE = "room-write"
const val TAG_ROOM_KEYBOARD = "room-keyboard"
const val TAG_ROOM_TYPED = "room-typed"
const val TAG_ROOM_SPEAK = "room-speak"
const val TAG_ROOM_SPEAK_CANCEL = "room-speak-cancel"
const val TAG_ROOM_SPOKEN = "room-spoken"
const val TAG_ROOM_SPOKEN_DONE = "room-spoken-done"
const val TAG_ROOM_SPOKEN_SEND = "room-spoken-send"
const val TAG_ROOM_SPOKEN_PROBLEM = "room-spoken-problem"
const val TAG_ROOM_LEAVE = "room-leave"
const val TAG_ROOM_STAY = "room-stay"
const val TAG_ROOM_LEAVE_NOW = "room-leave-now"
