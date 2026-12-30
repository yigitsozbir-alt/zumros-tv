package tv.zumros.app.ui.watch

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.watch.Person
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.RoomInvite
import tv.zumros.app.core.watch.ShownReaction
import tv.zumros.app.ui.components.ActionRow
import tv.zumros.app.ui.components.Clock
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosIcon
import tv.zumros.app.ui.components.clockText
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.components.monogramOf
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.theme.RosePalette
import tv.zumros.app.ui.theme.WatchPalette
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosTheme
import tv.zumros.app.ui.theme.ZumrosType

/** Watch Party as the app's screen receives it. */
@Immutable
class WatchSide(val state: WatchUiState, val actions: WatchActions)

/**
 * Watch Party over the picture: its [page] when one is open, and otherwise what it has to say.
 * The pages wear Watch Party's own colours. A notice wears the player's: rose gold outside a
 * room, amber in one.
 */
@Composable
fun WatchLayer(side: WatchSide, page: WatchPage?, noticesShown: Boolean) {
    val state = side.state
    ZumrosTheme(if (page != null || state.inRoom) WatchPalette else RosePalette) {
        Box(Modifier.fillMaxSize()) {
            when (page) {
                null -> if (noticesShown) state.notice?.let { WatchNoticeCard(it, Modifier.align(Alignment.BottomEnd)) }
                WatchPage.Home -> HomePage(state, side.actions)
                is WatchPage.Invitation -> InvitationPage(page.invite, state, side.actions)
                is WatchPage.FriendRequest -> RequestPage(page.from, state, side.actions)
                is WatchPage.NewRoom -> NewRoomPage(page, state, side.actions)
                WatchPage.MyCode -> CodePage(state, side.actions)
                is WatchPage.InRoom -> state.room?.let { RoomPanel(page, it, state, side.actions) }
            }
            if (noticesShown || page is WatchPage.InRoom) RisingReactions(state, panelOpen = page is WatchPage.InRoom)
        }
    }
}

// --- Home ---

@Composable
private fun HomePage(state: WatchUiState, actions: WatchActions) {
    val firstFocus = remember { FocusRequester() }
    val people = remember { FocusRequester() }
    var pressed by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val room = state.room
    val invite = state.invites.firstOrNull()
    // Down reaches whoever waits for an answer, not the tile that happens to be nearest.
    val aboveThePeople = Modifier.focusProperties { down = people }
    Box(
        Modifier
            .fillMaxSize()
            .onFocusChanged { focused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) pressed = true
                false
            }
            .testTag(TAG_WATCH_HOME),
    ) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(ZumrosDimens.SafeHorizontal + ZumrosDimens.WatchColumnWidth + ZumrosDimens.SpaceL)
                .enterFrom(offsetX = -ZumrosMotion.PanelEnterOffset)
                .background(ZumrosColors.Panel)
                .padding(start = ZumrosDimens.SafeHorizontal, end = ZumrosDimens.SpaceL)
                .padding(vertical = ZumrosDimens.SafeVertical),
        ) {
            WatchMark()
            Spacer(Modifier.height(ZumrosDimens.SpaceL))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.watch_name),
                    style = ZumrosType.Display,
                    color = ZumrosColors.TextPrimary,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                ZumrosButton(
                    text = stringResource(R.string.watch_reload),
                    onClick = {
                        // Whoever asks for news wants it under the thumb.
                        pressed = false
                        actions.onReload()
                    },
                    modifier = Modifier.testTag(TAG_WATCH_RELOAD),
                )
            }
            Text(
                text = state.error?.let { watchErrorText(it) } ?: homeStatus(state),
                style = ZumrosType.Body,
                color = if (state.error != null) ZumrosColors.Error else ZumrosColors.TextSecondary,
                modifier = Modifier.testTag(TAG_WATCH_STATUS),
            )
            SectionTitle(stringResource(R.string.watch_my_rooms))
            Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm)) {
                val first = Modifier.focusRequester(firstFocus)
                if (room != null) {
                    RoomCard(room, onClick = actions::onEnterRoom, modifier = first.then(aboveThePeople))
                } else {
                    NewRoomCard(
                        onClick = { actions.onOpenPage(WatchPage.NewRoom()) },
                        modifier = (if (invite == null) first else Modifier).then(aboveThePeople),
                    )
                }
                val tickets = state.invites.take(TICKETS_SHOWN)
                Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm)) {
                    tickets.forEachIndexed { index, ticket ->
                        InviteTicket(
                            invite = ticket,
                            onClick = { actions.onOpenPage(WatchPage.Invitation(ticket)) },
                            modifier = (if (index == 0 && room == null) first else Modifier)
                                .then(if (index == tickets.lastIndex) aboveThePeople else Modifier),
                        )
                    }
                }
            }
            SectionTitle(stringResource(R.string.watch_friends))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
            ) {
                val firstPerson = (state.requests + state.friends).firstOrNull()?.userId
                fun entry(userId: String?) = if (userId == firstPerson) Modifier.focusRequester(people) else Modifier
                state.requests.forEach { person ->
                    PersonTile(
                        name = person.name,
                        tag = personTag(person.userId),
                        note = stringResource(R.string.watch_request),
                        onClick = { actions.onOpenPage(WatchPage.FriendRequest(person)) },
                        modifier = entry(person.userId),
                    )
                }
                state.friends.forEach { person ->
                    PersonTile(
                        name = person.name,
                        tag = personTag(person.userId),
                        onClick = { if (room != null) actions.onEnterRoom() else actions.onOpenPage(WatchPage.NewRoom()) },
                        modifier = entry(person.userId),
                    )
                }
                PersonTile(
                    name = stringResource(R.string.watch_my_code),
                    tag = TAG_WATCH_CODE,
                    letter = ADD,
                    onClick = { actions.onOpenPage(WatchPage.MyCode) },
                    modifier = entry(null),
                )
            }
        }
        Clock(Modifier.align(Alignment.TopEnd).padding(horizontal = ZumrosDimens.SafeHorizontal, vertical = ZumrosDimens.SafeVertical))
    }
    // What to do first can change at any moment. A focus the viewer has moved stays where it is,
    // unless what it was on has gone.
    LaunchedEffect(room?.id, state.invites) { if (!pressed || !focused) requestSafely(firstFocus) }
}

@Composable
private fun homeStatus(state: WatchUiState): String = when {
    !state.loaded -> stringResource(R.string.watch_loading)
    state.room != null && state.invites.isNotEmpty() -> stringResource(R.string.watch_status_room_invites, state.invites.size)
    state.room != null -> stringResource(R.string.watch_status_room)
    state.invites.isNotEmpty() -> stringResource(R.string.watch_status_invites, state.invites.size)
    state.requests.isNotEmpty() -> stringResource(R.string.watch_status_requests, state.requests.size)
    else -> stringResource(R.string.watch_status_empty)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = ZumrosType.Heading,
        color = ZumrosColors.TextPrimary,
        modifier = Modifier.padding(top = ZumrosDimens.SpaceM, bottom = ZumrosDimens.SpaceS).semantics { heading() },
    )
}

@Composable
private fun RoomCard(room: Room, onClick: () -> Unit, modifier: Modifier) {
    FocusCard(
        onClick = onClick,
        modifier = modifier
            .size(ZumrosDimens.WatchCardWidth, ZumrosDimens.WatchCardHeight)
            .testTag(TAG_WATCH_ROOM_CARD),
    ) {
        Column(Modifier.fillMaxSize().padding(ZumrosDimens.SpaceM)) {
            Text(room.name, style = ZumrosType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = stringResource(
                    R.string.watch_room_closes,
                    stringResource(R.string.watch_people, room.members.size),
                    clockText(room.expiresAt).time,
                ),
                style = ZumrosType.Caption,
                color = ZumrosColors.TextSecondary,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = room.channel?.name ?: stringResource(R.string.watch_room_no_channel),
                style = ZumrosType.Label,
                color = ZumrosColors.AccentSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Seats(room, ZumrosDimens.SeatSizeSmall)
        }
    }
}

@Composable
private fun NewRoomCard(onClick: () -> Unit, modifier: Modifier) {
    FocusCard(
        onClick = onClick,
        modifier = modifier
            .size(ZumrosDimens.WatchCardWidth, ZumrosDimens.WatchCardHeight)
            .testTag(TAG_WATCH_NEW_ROOM),
    ) {
        Column(Modifier.fillMaxSize().padding(ZumrosDimens.SpaceM), verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
            ZumrosIcon(R.drawable.ic_seats, size = ZumrosDimens.SeatSize, tint = ZumrosColors.Accent)
            Text(stringResource(R.string.watch_new_room), style = ZumrosType.Title, maxLines = 1)
            Text(
                text = stringResource(R.string.watch_new_room_body),
                style = ZumrosType.Caption,
                color = ZumrosColors.TextSecondary,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun InviteTicket(invite: RoomInvite, onClick: () -> Unit, modifier: Modifier) {
    FocusCard(
        onClick = onClick,
        modifier = modifier
            .size(ZumrosDimens.WatchTicketWidth, ZumrosDimens.WatchTicketHeight)
            .testTag(TAG_WATCH_TICKET),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = ZumrosDimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
        ) {
            Letter(invite.from.name, ZumrosDimens.SeatSize, lit = true)
            Column {
                Text(invite.from.name, style = ZumrosType.Heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.watch_invited_you), style = ZumrosType.Caption, color = ZumrosColors.TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PersonTile(
    name: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
    note: String? = null,
    letter: String = monogramOf(name),
) {
    FocusCard(
        onClick = onClick,
        modifier = modifier.size(ZumrosDimens.WatchPersonWidth, ZumrosDimens.WatchPersonHeight).testTag(tag),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = ZumrosDimens.SpaceS, horizontal = ZumrosDimens.SpaceXs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(ZumrosDimens.WatchPersonTile).background(ZumrosColors.Tile, ZumrosShapes.Tile), contentAlignment = Alignment.Center) {
                Text(letter, style = ZumrosType.Title, color = ZumrosColors.AccentSoft)
            }
            Text(
                text = name,
                style = ZumrosType.Caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = ZumrosDimens.SpaceXs),
            )
            if (note != null) Text(note, style = ZumrosType.Caption, color = ZumrosColors.Accent, maxLines = 1)
        }
    }
}

// --- Seats ---

/** The room's eight seats: who is here is lit, who is away is dim, and an empty seat is an outline. */
@Composable
internal fun Seats(room: Room, size: Dp, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        room.members.take(Room.SEATS).forEach { Letter(it.name, size, lit = it.online) }
        repeat((Room.SEATS - room.members.size).coerceAtLeast(0)) {
            Box(Modifier.size(size).border(ZumrosDimens.BorderThin, ZumrosColors.Outline, ZumrosShapes.Tile))
        }
    }
}

@Composable
internal fun Letter(name: String, size: Dp, lit: Boolean) {
    Box(
        Modifier
            .size(size)
            .background(ZumrosColors.Tile, ZumrosShapes.Tile)
            .then(if (lit) Modifier.border(ZumrosDimens.BorderThin, ZumrosColors.Accent, ZumrosShapes.Tile) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = monogramOf(name),
            style = ZumrosType.Label,
            color = if (lit) ZumrosColors.AccentSoft else ZumrosColors.TextSecondary,
            maxLines = 1,
        )
    }
}

// --- Dialogs ---

@Composable
private fun WatchDialog(title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(ZumrosColors.Dim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(ZumrosDimens.WatchDialogWidth)
                .enterFrom(offsetY = ZumrosMotion.PanelEnterOffset)
                .background(ZumrosColors.Dialog, ZumrosShapes.Panel)
                .padding(ZumrosDimens.DialogPadding)
                .testTag(tag),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
        ) {
            WatchMark()
            Text(title, style = ZumrosType.Title, color = ZumrosColors.TextPrimary, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun DialogText(text: String) = Text(text, style = ZumrosType.Body, color = ZumrosColors.TextSecondary)

@Composable
internal fun WatchErrorLine(error: WatchError?) {
    if (error != null) {
        Text(
            watchErrorText(error),
            style = ZumrosType.Label,
            color = ZumrosColors.Error,
            modifier = Modifier.testTag(TAG_WATCH_ERROR),
        )
    }
}

/** Two answers side by side; the one that has the focus first is the one that does what the page is for. */
@Composable
private fun Answers(yes: String, no: String, busy: Boolean, onYes: () -> Unit, onNo: () -> Unit) {
    val firstFocus = remember { FocusRequester() }
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm), modifier = Modifier.padding(top = ZumrosDimens.SpaceS)) {
        ZumrosButton(
            text = yes,
            onClick = onYes,
            primary = true,
            loading = busy,
            modifier = Modifier.weight(1f).focusRequester(firstFocus).testTag(TAG_WATCH_YES),
        )
        ZumrosButton(text = no, onClick = onNo, modifier = Modifier.weight(1f).testTag(TAG_WATCH_NO))
    }
    LaunchedEffect(Unit) { requestSafely(firstFocus) }
}

@Composable
private fun InvitationPage(invite: RoomInvite, state: WatchUiState, actions: WatchActions) =
    WatchDialog(stringResource(R.string.watch_invite_title, invite.from.name), TAG_WATCH_INVITATION) {
        DialogText(stringResource(R.string.watch_invite_body))
        val other = state.room
        DialogText(
            if (other != null) stringResource(R.string.watch_invite_other_room, other.name) else stringResource(R.string.watch_invite_delay),
        )
        WatchErrorLine(state.error)
        Answers(
            yes = stringResource(R.string.watch_join),
            no = stringResource(R.string.watch_decline),
            busy = state.busy,
            onYes = { actions.onJoin(invite) },
            onNo = { actions.onDecline(invite) },
        )
    }

@Composable
private fun RequestPage(from: Person, state: WatchUiState, actions: WatchActions) =
    WatchDialog(stringResource(R.string.watch_request_title, from.name), TAG_WATCH_REQUEST) {
        DialogText(stringResource(R.string.watch_request_body))
        WatchErrorLine(state.error)
        Answers(
            yes = stringResource(R.string.watch_accept),
            no = stringResource(R.string.watch_reject),
            busy = state.busy,
            onYes = { actions.onAnswerRequest(from, accept = true) },
            onNo = { actions.onAnswerRequest(from, accept = false) },
        )
    }

@Composable
private fun CodePage(state: WatchUiState, actions: WatchActions) =
    WatchDialog(stringResource(R.string.watch_my_code_title), TAG_WATCH_CODE_PAGE) {
        Text(
            text = state.friendCode ?: "····-····",
            style = ZumrosType.Code,
            color = ZumrosColors.AccentSoft,
            modifier = Modifier.testTag(TAG_WATCH_CODE_TEXT),
        )
        DialogText(stringResource(R.string.watch_my_code_body))
        WatchErrorLine(state.error)
        Answers(
            yes = stringResource(R.string.watch_close),
            no = stringResource(R.string.watch_my_code_new),
            busy = false,
            onYes = actions::onWatchBack,
            onNo = actions::onNewCode,
        )
    }

@Composable
private fun NewRoomPage(page: WatchPage.NewRoom, state: WatchUiState, actions: WatchActions) =
    WatchDialog(stringResource(R.string.watch_new_room), TAG_WATCH_NEW_ROOM_PAGE) {
        val firstFocus = remember { FocusRequester() }
        DialogText(stringResource(R.string.watch_new_room_note))
        stringArrayResource(R.array.watch_room_names).forEachIndexed { index, name ->
            ActionRow(
                text = name,
                onClick = { actions.onCreateRoom(name) },
                modifier = (if (index == 0) Modifier.focusRequester(firstFocus) else Modifier).testTag(roomNameTag(index)),
            )
        }
        ActionRow(
            text = stringResource(R.string.watch_who_chooses),
            value = stringResource(if (page.everyoneChooses) R.string.watch_everyone else R.string.watch_only_me),
            onClick = { actions.onOpenPage(WatchPage.NewRoom(!page.everyoneChooses)) },
            modifier = Modifier.testTag(TAG_WATCH_WHO_CHOOSES),
        )
        WatchErrorLine(state.error)
        LaunchedEffect(Unit) { requestSafely(firstFocus) }
    }

// --- Over the picture ---

@Composable
private fun WatchNoticeCard(notice: WatchNotice, modifier: Modifier) {
    val (title, line) = noticeText(notice)
    Row(
        modifier = modifier
            .padding(end = ZumrosDimens.FloatingInsetHorizontal, bottom = ZumrosDimens.WatchNoticeBottom)
            .width(ZumrosDimens.WatchNoticeWidth)
            .enterFrom(offsetY = ZumrosMotion.BannerEnterOffset, durationMs = ZumrosMotion.BANNER_ENTER_MS)
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
            .padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceSm)
            .testTag(TAG_WATCH_NOTICE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        ZumrosIcon(R.drawable.ic_seats, size = ZumrosDimens.SpaceL, tint = ZumrosColors.Accent)
        Column {
            Text(title, style = ZumrosType.Heading, color = ZumrosColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line != null) {
                Text(line, style = ZumrosType.Body, color = ZumrosColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun noticeText(notice: WatchNotice): Pair<String, String?> = when (notice) {
    WatchNotice.RoomFollows -> stringResource(R.string.watch_notice_follows) to stringResource(R.string.watch_notice_follows_body)
    is WatchNotice.ChangedBy ->
        stringResource(R.string.watch_notice_changed, notice.name ?: stringResource(R.string.watch_gone_member)) to
            stringResource(R.string.watch_notice_changed_body, notice.channel)

    is WatchNotice.NotInList -> stringResource(R.string.watch_notice_missing) to stringResource(R.string.watch_notice_missing_body, notice.channel)
    is WatchNotice.Apart ->
        stringResource(R.string.watch_place_apart) to stringResource(R.string.watch_notice_apart_body, notice.channel)

    is WatchNotice.Overtaken ->
        stringResource(R.string.watch_notice_overtaken) to stringResource(R.string.watch_notice_apart_body, notice.channel)

    is WatchNotice.NotTaken ->
        stringResource(R.string.watch_place_adrift) to stringResource(R.string.watch_notice_apart_body, notice.channel)

    is WatchNotice.Message -> (notice.name ?: stringResource(R.string.watch_gone_member)) to notice.text
    WatchNotice.ConnectionLost -> stringResource(R.string.watch_notice_lost) to stringResource(R.string.watch_notice_lost_body)
    is WatchNotice.Invited -> stringResource(R.string.watch_invite_title, notice.name) to stringResource(R.string.watch_notice_open_body)
    is WatchNotice.WantsToBeFriends ->
        stringResource(R.string.watch_notice_request, notice.name) to stringResource(R.string.watch_notice_open_body)

    is WatchNotice.StillOpen -> stringResource(R.string.watch_notice_still_open, notice.room) to stringResource(R.string.watch_notice_open_body)
    WatchNotice.Removed -> stringResource(R.string.watch_notice_removed) to stringResource(R.string.watch_notice_goes_on)
    WatchNotice.Closed -> stringResource(R.string.watch_notice_closed) to stringResource(R.string.watch_notice_goes_on)
    WatchNotice.Expired -> stringResource(R.string.watch_notice_expired) to stringResource(R.string.watch_notice_goes_on)
}

@Composable
internal fun watchErrorText(error: WatchError): String = stringResource(
    when (error) {
        WatchError.OFFLINE -> R.string.watch_error_offline
        WatchError.INVITE_GONE -> R.string.watch_error_gone
        WatchError.ALREADY_IN_ROOM -> R.string.watch_error_other_room
        WatchError.ROOM_FULL -> R.string.watch_error_full
        WatchError.TOO_MANY -> R.string.watch_error_too_many
        WatchError.FAILED -> R.string.watch_error_failed
    },
)

/** At most three at a time, each in a column of its own beside the room's panel or at the screen's edge. */
@Composable
private fun BoxScope.RisingReactions(state: WatchUiState, panelOpen: Boolean) {
    val room = state.room ?: return
    val edge = ZumrosDimens.FloatingInsetHorizontal +
        if (panelOpen) ZumrosDimens.RoomPanelWidth + ZumrosDimens.SpaceS else ZumrosDimens.SpaceXs
    state.reactions.takeLast(REACTION_COLUMNS).forEach { reaction ->
        key(reaction.key) {
            RisingReaction(
                reaction = reaction,
                name = room.nameOf(reaction.userId).orEmpty(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = edge + ZumrosDimens.ReactionColumn * (reaction.key % REACTION_COLUMNS).toInt(),
                        bottom = ZumrosDimens.WatchNoticeBottom,
                    ),
            )
        }
    }
}

@Composable
private fun RisingReaction(reaction: ShownReaction, name: String, modifier: Modifier) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(ZumrosMotion.REACTION_MS, easing = LinearEasing)) }
    Column(
        modifier
            .width(ZumrosDimens.ReactionColumn)
            .testTag(TAG_WATCH_REACTION)
            .graphicsLayer {
                translationY = -ZumrosDimens.ReactionRise.toPx() * progress.value
                alpha = ((1f - progress.value) / REACTION_FADE).coerceAtMost(1f)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(reaction.emoji, style = ZumrosType.Display)
        Text(
            text = name,
            style = ZumrosType.Caption,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(ZumrosColors.Dim, CircleShape).padding(horizontal = ZumrosDimens.SpaceS),
        )
    }
}

private const val TICKETS_SHOWN = 2
private const val ADD = "+"
private const val REACTION_COLUMNS = 3

/** The last two fifths of a reaction's way, where it fades. */
private const val REACTION_FADE = 0.4f

internal fun roomNameTag(index: Int) = "watch-room-name:$index"
internal fun personTag(userId: String) = "watch-person:$userId"

const val TAG_WATCH_HOME = "watch-home"
const val TAG_WATCH_STATUS = "watch-status"
const val TAG_WATCH_ROOM_CARD = "watch-room-card"
const val TAG_WATCH_NEW_ROOM = "watch-new-room"
const val TAG_WATCH_TICKET = "watch-ticket"
const val TAG_WATCH_CODE = "watch-code"
const val TAG_WATCH_RELOAD = "watch-reload"
const val TAG_WATCH_INVITATION = "watch-invitation"
const val TAG_WATCH_REQUEST = "watch-request"
const val TAG_WATCH_CODE_PAGE = "watch-code-page"
const val TAG_WATCH_CODE_TEXT = "watch-code-text"
const val TAG_WATCH_NEW_ROOM_PAGE = "watch-new-room-page"
const val TAG_WATCH_WHO_CHOOSES = "watch-who-chooses"
const val TAG_WATCH_YES = "watch-yes"
const val TAG_WATCH_NO = "watch-no"
const val TAG_WATCH_ERROR = "watch-error"
const val TAG_WATCH_NOTICE = "watch-notice"
const val TAG_WATCH_REACTION = "watch-reaction"
