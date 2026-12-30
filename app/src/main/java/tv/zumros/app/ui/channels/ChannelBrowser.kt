package tv.zumros.app.ui.channels

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.ui.ChannelEditor
import tv.zumros.app.ui.ChannelGuide
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.PlaylistNotice
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ChannelMonogram
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.IconAction
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.SlottedRows
import tv.zumros.app.ui.components.ZumrosIcon
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.components.rememberRowSlots
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.playlistNoticeText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/** Which control should take focus next; it is cleared once that control has taken it. */
internal sealed interface FocusTarget {
    data class Row(val key: String?, val fallbackPosition: Int = 0) : FocusTarget

    /** The category selector at the top of the channel panel. */
    data object Selector : FocusTarget

    /** Search's first way in: its keyboard on a TV, its text field on a touch screen. */
    data object SearchInput : FocusTarget
    data object None : FocusTarget
}

/** What the browser remembers about focus without recomposing. */
private class FocusMemory {
    var rowKey: String? = null
    var rowPosition = 0

    /** Where Back from search returns. */
    var beforeSearch: FocusTarget.Row? = null

    /** Where focus was when the categories opened, for when they close with nothing chosen. */
    var beforeCategories: FocusTarget = FocusTarget.Selector

    /** What the last composition showed, to tell that search or the categories have just closed. */
    var searching = false
    var categoriesOpen = false
}

/**
 * Everything the channel list is: a compact panel floating over the playing video, the search
 * panel that takes its place, and a channel's dialog. Only one of them shows at a time, and the
 * video keeps playing behind each. The panel opens focused on the playing channel; focus is
 * restored by channel key, never by position.
 *
 * [keyboard] is the on-screen keyboard's insets: on a touch screen, search ends above it.
 */
@Composable
fun ChannelBrowser(
    guide: ChannelGuide,
    playingKey: String?,
    notice: PlaylistNotice?,
    actions: TvActions,
    modifier: Modifier = Modifier,
    keyboard: WindowInsets = WindowInsets.ime,
    watch: WatchEntry? = null,
) {
    val lineup = guide.lineup ?: return
    val editor = guide.editor
    val dialog = editor?.takeUnless { it is ChannelEditor.Moving }
    // A search that is already open when the browser appears (the screen was rebuilt) is typed into again.
    var focusTarget by remember {
        mutableStateOf(if (guide.searching) FocusTarget.SearchInput else FocusTarget.Row(playingKey))
    }
    val memory = remember { FocusMemory() }

    // Search or the categories have closed with nothing chosen: focus returns to where it was
    // before they opened, by channel key, also when the rows were rebuilt meanwhile. A target
    // chosen as they closed (a category, a move) wins. This is decided in the composition that
    // brings the channels back, not in an effect a frame later: the rows are then first laid
    // out around that channel, and never for a frame or two from the top of the list.
    val returnTo: FocusTarget? = when {
        editor != null -> null
        // A search that was open when the screen was rebuilt has no place to return to.
        memory.searching && !guide.searching -> (memory.beforeSearch ?: FocusTarget.Row(playingKey))
            .takeIf { focusTarget == FocusTarget.None || focusTarget == FocusTarget.SearchInput }
        memory.categoriesOpen && !guide.categoriesOpen -> memory.beforeCategories.takeIf { focusTarget == FocusTarget.None }
        else -> null
    }
    SideEffect {
        memory.searching = guide.searching
        memory.categoriesOpen = guide.categoriesOpen
        if (returnTo != null) focusTarget = returnTo
    }
    val target = returnTo ?: focusTarget

    // A dialog takes the panel's place. When it closes, or a move starts, focus returns to the
    // edited channel, or to its old place if it left the list (hidden). The target is set while
    // the dialog is open, so the panel comes back already scrolled to that row.
    var editorWasOpen by remember { mutableStateOf(false) }
    var editorPosition by remember { mutableIntStateOf(0) }
    LaunchedEffect(editor) {
        val opened = editor != null && !editorWasOpen
        editorWasOpen = editor != null
        if (opened) editorPosition = guide.rows?.positionOf(requireNotNull(editor).key)?.coerceAtLeast(0) ?: 0
        if (editor != null && (opened || editor is ChannelEditor.Moving)) {
            focusTarget = FocusTarget.Row(editor.key, editorPosition)
        }
    }

    val openSearch = {
        if (!guide.searching) memory.beforeSearch = FocusTarget.Row(memory.rowKey ?: playingKey, memory.rowPosition)
        focusTarget = FocusTarget.SearchInput
        actions.onOpenSearch()
    }
    val onRowFocused = { key: String, position: Int ->
        memory.rowKey = key
        memory.rowPosition = position
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            dialog != null -> ChannelDialog(editor = dialog, lineup = lineup, actions = actions, keyboard = keyboard)

            guide.searching -> SearchPanel(
                guide = guide,
                lineup = lineup,
                playingKey = playingKey,
                focusTarget = target,
                onFocusTaken = { focusTarget = FocusTarget.None },
                onRowFocused = onRowFocused,
                actions = actions,
                keyboard = keyboard,
            )

            else -> ChannelPanel(
                guide = guide,
                lineup = lineup,
                playingKey = playingKey,
                notice = notice,
                focusTarget = target,
                onFocusTaken = { focusTarget = FocusTarget.None },
                onRowFocused = onRowFocused,
                onOpenCategories = { from ->
                    memory.beforeCategories = from
                    actions.onOpenCategories()
                },
                onCategory = { category ->
                    // The playing channel when the category holds it, else the category's first.
                    focusTarget = FocusTarget.Row(playingKey)
                    actions.onCategorySelected(category)
                },
                onSearch = openSearch,
                actions = actions,
                watch = watch,
            )
        }
    }
}

/**
 * The channel panel: about a third of the screen's width, floating at the left with the video
 * all around it. Its header names the category shown and holds Search and Settings; below, the
 * category's channels in lineup order. The categories take the channels' place in the same
 * panel while they are open, under the same Search and Settings. On a phone held upright it
 * fills the space under the video.
 */
@Composable
private fun ChannelPanel(
    guide: ChannelGuide,
    lineup: Lineup,
    playingKey: String?,
    notice: PlaylistNotice?,
    focusTarget: FocusTarget,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    onOpenCategories: (from: FocusTarget) -> Unit,
    onCategory: (Category) -> Unit,
    onSearch: () -> Unit,
    actions: TvActions,
    watch: WatchEntry?,
) {
    val layout = LocalScreenLayout.current
    val editor = guide.editor
    val moving = editor is ChannelEditor.Moving
    var watchFocused by remember { mutableStateOf(false) }
    val watchModifier = Modifier.onFocusChanged { watchFocused = it.isFocused }
    val listFocusable = editor == null && !guide.categoriesOpen
    val selectorFocus = remember { FocusRequester() }
    val rows = guide.rows
    val empty = rows == null || rows.size == 0

    Column(
        modifier = Modifier
            .floatingPanel(compact = layout.compact, width = ZumrosDimens.ChannelPanelWidth)
            .testTag(TAG_CHANNEL_LIST),
    ) {
        if (guide.categoriesOpen) {
            CategoryList(
                guide = guide,
                onCategory = onCategory,
                onClose = actions::onBack,
                onSearch = onSearch,
                onSettings = actions::onOpenSettings,
                watch = watch,
                watchModifier = watchModifier,
                hint = if (watchFocused && watch != null) stringResource(watchHint(watch)) else null,
            )
        } else {
            PanelHeader(
                guide = guide,
                focusable = listFocusable,
                selectorFocus = selectorFocus,
                onOpenCategories = { onOpenCategories(FocusTarget.Selector) },
                onSearch = onSearch,
                onSettings = actions::onOpenSettings,
                watch = watch,
                watchModifier = watchModifier,
            )
            if (notice != null) {
                Text(
                    text = playlistNoticeText(notice, lineup.size),
                    style = ZumrosType.Caption,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceXs).padding(bottom = ZumrosDimens.SpaceS),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (empty) {
                    if (guide.category == Category.Favorites) EmptyText(stringResource(R.string.channel_list_favorites_empty))
                } else {
                    key(guide.category) {
                        ChannelRows(
                            rows = requireNotNull(rows),
                            lineup = lineup,
                            playingKey = playingKey,
                            editor = editor,
                            // In one category every row would repeat its name.
                            showGroup = guide.category !is Category.Group,
                            listFocusable = listFocusable,
                            focusTarget = focusTarget,
                            onFocusTaken = onFocusTaken,
                            onRowFocused = onRowFocused,
                            upTarget = selectorFocus,
                            onLeft = { key, position -> onOpenCategories(FocusTarget.Row(key, position)) },
                            actions = actions,
                        )
                    }
                }
            }
            if (layout.touch && moving) {
                MoveButtons(actions)
            } else {
                PanelHint(
                    stringResource(
                        if (watchFocused && watch != null) watchHint(watch) else listHint(moving = moving, touch = layout.touch),
                    ),
                )
            }
        }
    }

    // Targets outside the channel rows: the selector, also when a category has no channel to focus.
    LaunchedEffect(focusTarget, empty, listFocusable) {
        if (!listFocusable) return@LaunchedEffect
        if (focusTarget == FocusTarget.Selector || focusTarget is FocusTarget.Row && empty) {
            requestSafely(selectorFocus)
            onFocusTaken()
        }
    }
}

/**
 * How a panel sits over the video: inset from the screen's edge, rounded, nearly opaque, and
 * arriving with a short fade and slide. On an upright phone it fills the space it is given.
 */
@Composable
internal fun Modifier.floatingPanel(compact: Boolean, width: Dp? = null): Modifier {
    val layout = LocalScreenLayout.current
    return if (compact) {
        fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Background)
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical)
    } else {
        val horizontal = if (layout.touch) layout.marginHorizontal else ZumrosDimens.FloatingInsetHorizontal
        val vertical = if (layout.touch) layout.marginVertical else ZumrosDimens.FloatingInsetVertical
        padding(horizontal = horizontal, vertical = vertical)
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .fillMaxHeight()
            .enterFrom(offsetX = -ZumrosMotion.PanelEnterOffset)
            .blockTouchesBelow()
            .background(ZumrosColors.Panel, ZumrosShapes.Panel)
            .padding(ZumrosDimens.PanelPadding)
    }
}

/** The category shown, as the control that opens the categories; Search and Settings beside it. */
@Composable
private fun PanelHeader(
    guide: ChannelGuide,
    focusable: Boolean,
    selectorFocus: FocusRequester,
    onOpenCategories: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    watch: WatchEntry?,
    watchModifier: Modifier,
) {
    val count = guide.rows?.size ?: 0
    // Search and Settings stand level with the category's name, where they also stand above the categories.
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = ZumrosDimens.SpaceS),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        FocusCard(
            onClick = onOpenCategories,
            focusable = focusable,
            container = ZumrosColors.Transparent,
            modifier = Modifier
                .weight(1f)
                .focusRequester(selectorFocus)
                .testTag(TAG_CATEGORY_SELECTOR),
        ) {
            Column(Modifier.padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceXs)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = categoryLabel(guide.category),
                        style = ZumrosType.Title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ZumrosIcon(
                        R.drawable.ic_chevron_down,
                        tint = ZumrosColors.TextSecondary,
                        modifier = Modifier.padding(start = ZumrosDimens.SpaceXs),
                    )
                }
                Text(
                    text = pluralStringResource(R.plurals.channel_list_count, count, count),
                    style = ZumrosType.Caption,
                    color = ZumrosColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
        HeaderActions(onSearch = onSearch, onSettings = onSettings, focusable = focusable, watch = watch, watchModifier = watchModifier)
    }
}

/** The way to Watch Party from the channel panel; null where the account has none. */
@Immutable
class WatchEntry(
    /** Invitations and requests that wait for an answer. */
    val waiting: Int,
    val inRoom: Boolean,
    val onOpen: () -> Unit,
)

/** The two seats, with the count of what waits for an answer on their corner. */
@Composable
private fun WatchAction(entry: WatchEntry, focusable: Boolean, modifier: Modifier) {
    Box(modifier) {
        IconAction(
            icon = R.drawable.ic_seats,
            label = stringResource(R.string.watch_name),
            onClick = entry.onOpen,
            focusable = focusable,
            modifier = Modifier.testTag(TAG_WATCH_ENTRY),
        )
        if (entry.waiting > 0) {
            Box(
                Modifier
                    // A focused card is drawn above its neighbours.
                    .zIndex(1f)
                    .align(Alignment.TopEnd)
                    .defaultMinSize(minWidth = ZumrosDimens.BadgeSize, minHeight = ZumrosDimens.BadgeSize)
                    .background(ZumrosColors.Accent, ZumrosShapes.Marker),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = entry.waiting.toString(),
                    style = ZumrosType.Caption,
                    color = ZumrosColors.OnAccent,
                    maxLines = 1,
                    modifier = Modifier.testTag(TAG_WATCH_WAITING),
                )
            }
        }
    }
}

/** Search and Settings, at the panel's top right whatever it shows below. */
@Composable
private fun HeaderActions(
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    focusable: Boolean = true,
    searchFocus: FocusRequester? = null,
    watch: WatchEntry? = null,
    watchModifier: Modifier = Modifier,
) {
    if (watch != null) WatchAction(watch, focusable, watchModifier)
    IconAction(
        icon = R.drawable.ic_search,
        label = stringResource(R.string.channel_list_search),
        onClick = onSearch,
        focusable = focusable,
        modifier = (if (searchFocus != null) Modifier.focusRequester(searchFocus) else Modifier).testTag(TAG_SEARCH),
    )
    IconAction(
        icon = R.drawable.ic_settings,
        label = stringResource(R.string.settings_title),
        onClick = onSettings,
        focusable = focusable,
        modifier = Modifier.testTag(TAG_SETTINGS),
    )
}

/**
 * The categories, each with the number of channels it really holds, in the channels' place.
 * It opens focused on the category shown. OK chooses one; Right or Back returns to the channels.
 *
 * Search and Settings stand above them as they do above the channels. The categories are one
 * press from any channel and few, so both stay within a few presses however long the channel
 * list is and however far down it the viewer is.
 */
@Composable
private fun ColumnScope.CategoryList(
    guide: ChannelGuide,
    onCategory: (Category) -> Unit,
    onClose: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    watch: WatchEntry?,
    watchModifier: Modifier,
    hint: String?,
) {
    val selected = guide.categories.indexOfFirst { it.category == guide.category }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selected - CATEGORIES_ABOVE_FOCUS).coerceAtLeast(0))
    val selectedFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val slots = rememberRowSlots(
        row = ZumrosDimens.CategoryRowHeight,
        gap = ZumrosDimens.ActionRowGap,
        edge = ZumrosDimens.ListEdge,
        rowsAbove = CATEGORIES_ABOVE_FOCUS,
    )

    // Laid out as the channels' header is, from the top: Search and Settings do not move when
    // the categories open.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        Text(
            text = stringResource(R.string.channel_list_categories),
            style = ZumrosType.Title,
            color = ZumrosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceXs),
        )
        HeaderActions(
            onSearch = onSearch,
            onSettings = onSettings,
            searchFocus = searchFocus,
            watch = watch,
            watchModifier = watchModifier,
        )
    }
    Spacer(Modifier.height(ZumrosDimens.SpaceSm))
    Box(Modifier.weight(1f)) {
        SlottedRows(slots) { wholeRows ->
            CategoryRows(guide, listState, selectedFocus, searchFocus, onCategory, onClose, wholeRows)
        }
    }
    // Its line is kept free, so that the categories do not move as focus reaches the seat icon.
    if (watch != null) PanelHint(hint.orEmpty())
}

@Composable
private fun CategoryRows(
    guide: ChannelGuide,
    listState: LazyListState,
    selectedFocus: FocusRequester,
    upTarget: FocusRequester,
    onCategory: (Category) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.ActionRowGap),
        contentPadding = PaddingValues(ZumrosDimens.ListEdge),
        modifier = modifier
            .testTag(TAG_CATEGORY_PANEL)
            .onPreviewKeyEvent { event ->
                if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) onClose()
                true
            },
    ) {
        itemsIndexed(guide.categories, key = { _, it -> categoryKey(it.category) }, contentType = { _, _ -> CATEGORY_ROW }) { index, entry ->
            val isSelected = entry.category == guide.category
            FocusCard(
                onClick = { onCategory(entry.category) },
                container = ZumrosColors.Transparent,
                contentColor = if (isSelected) ZumrosColors.Accent else ZumrosColors.TextSecondary,
                focusedContentColor = if (isSelected) ZumrosColors.Accent else ZumrosColors.TextPrimary,
                modifier = (if (isSelected) Modifier.focusRequester(selectedFocus) else Modifier)
                    .then(if (index == 0) Modifier.focusProperties { up = upTarget } else Modifier)
                    .fillMaxWidth()
                    .height(ZumrosDimens.CategoryRowHeight)
                    .testTag(categoryTag(entry.category))
                    .semantics { this.selected = isSelected },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = ZumrosDimens.SpaceSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = categoryLabel(entry.category),
                        style = ZumrosType.Menu,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = entry.count.toString(),
                        style = ZumrosType.Label,
                        color = ZumrosColors.TextSecondary,
                        modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                    )
                }
            }
            if (isSelected) {
                LaunchedEffect(Unit) { requestSafely(selectedFocus) }
            }
        }
    }
}

@Composable
private fun ChannelRows(
    rows: ChannelView,
    lineup: Lineup,
    playingKey: String?,
    editor: ChannelEditor?,
    showGroup: Boolean,
    listFocusable: Boolean,
    focusTarget: FocusTarget,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    upTarget: FocusRequester,
    onLeft: (key: String, position: Int) -> Unit,
    actions: TvActions,
) {
    val targetKey = (focusTarget as? FocusTarget.Row)?.let { target -> resolveTarget(rows, target) }
    val initialPosition = remember { targetKey?.let(rows::positionOf)?.coerceAtLeast(0) ?: 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialPosition - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    val rowFocus = remember { FocusRequester() }
    val movingKey = (editor as? ChannelEditor.Moving)?.key
    val slots = rememberRowSlots(
        row = ZumrosDimens.ChannelRowHeight,
        gap = ZumrosDimens.ChannelRowGap,
        edge = ZumrosDimens.ListEdge,
        rowsAbove = ROWS_ABOVE_FOCUS,
    )

    // A row composes only once it is in view; scroll it there before asking it to take focus.
    // A channel being moved stays in its slot while the others pass it.
    val keepInView = targetKey ?: movingKey
    LaunchedEffect(keepInView, rows) {
        val position = keepInView?.let(rows::positionOf) ?: return@LaunchedEffect
        if (position < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val fullyVisible = visible.drop(1).dropLast(1).any { it.index == position }
        if (movingKey != null || !fullyVisible) listState.scrollToItem((position - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    }

    SlottedRows(slots) { wholeRows ->
        LazyColumn(
            state = listState,
            modifier = wholeRows,
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.ChannelRowGap),
            contentPadding = PaddingValues(ZumrosDimens.ListEdge),
        ) {
            items(count = rows.size, key = { rows.keyAt(it) }, contentType = { CHANNEL_ROW }) { position ->
                val index = rows.indexAt(position)
                val channel = lineup.playlist.channels[index]
                val isTarget = channel.key == targetKey
                val moving = channel.key == movingKey
                ChannelRow(
                    channel = channel,
                    number = lineup.numberAt(index),
                    playing = channel.key == playingKey,
                    favorite = lineup.isFavorite(index),
                    hidden = lineup.isHidden(index),
                    moving = moving,
                    showGroup = showGroup,
                    focusable = listFocusable || moving,
                    onClick = { actions.onChannelSelected(channel.key) },
                    onOptions = { actions.onChannelOptions(channel.key) },
                    onLeft = { onLeft(channel.key, position) },
                    onMove = actions::onMoveChannel,
                    onMoveDone = actions::onCloseEditor,
                    modifier = Modifier
                        .then(if (isTarget) Modifier.focusRequester(rowFocus) else Modifier)
                        .then(if (position == 0) Modifier.focusProperties { up = upTarget } else Modifier)
                        .onFocusChanged { if (it.isFocused) onRowFocused(channel.key, position) },
                )
                // A target waits while something else holds focus, and is taken once the list is focusable again.
                if (isTarget && (listFocusable || moving)) {
                    LaunchedEffect(Unit) {
                        requestSafely(rowFocus)
                        onFocusTaken()
                    }
                }
            }
        }
    }
}

/**
 * One channel: its number, its tile, its name and, under it, what is known about it. The
 * playing channel carries the rose-gold bar and number; focus is the border and lighter fill,
 * so the two never look alike.
 */
@Composable
internal fun ChannelRow(
    channel: Channel,
    number: Int,
    playing: Boolean,
    favorite: Boolean,
    hidden: Boolean,
    moving: Boolean,
    showGroup: Boolean,
    focusable: Boolean,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    onLeft: (() -> Unit)?,
    onMove: (Int) -> Unit,
    onMoveDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = listOfNotNull(
        stringResource(R.string.channel_playing).takeIf { playing },
        stringResource(R.string.channel_favorite).takeIf { favorite },
        stringResource(R.string.channel_hidden).takeIf { hidden },
        stringResource(R.string.channel_moving).takeIf { moving },
    ).joinToString()
    val name = channelDisplayName(channel.name, number)
    val group = channel.group?.takeIf { showGroup }
    FocusCard(
        // A tap plays the channel, or ends its move; touching and holding opens its options.
        onClick = if (moving) onMoveDone else onClick,
        onLongClick = if (moving) null else onOptions,
        focusable = focusable,
        modifier = modifier
            .onPreviewKeyEvent { event -> handleRowKey(event, moving, onOptions, onLeft, onMove, onMoveDone) }
            .fillMaxWidth()
            .height(ZumrosDimens.ChannelRowHeight)
            .testTag(channelTag(channel.key))
            .semantics { if (state.isNotEmpty()) stateDescription = state },
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(end = ZumrosDimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(ZumrosDimens.SpaceM), contentAlignment = Alignment.Center) {
                if (playing) {
                    Box(
                        Modifier
                            .width(ZumrosDimens.PlayingMarkerWidth)
                            .height(ZumrosDimens.PlayingMarkerHeight)
                            .background(ZumrosColors.Accent, ZumrosShapes.Marker),
                    )
                }
            }
            Text(
                text = number.toString(),
                style = ZumrosType.Label,
                color = if (playing) ZumrosColors.Accent else ZumrosColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.width(ZumrosDimens.ChannelNumberWidth),
            )
            ChannelMonogram(name = name, size = ZumrosDimens.ChannelTileSize)
            Column(Modifier.weight(1f).padding(start = ZumrosDimens.SpaceM)) {
                // Without a second line the name may use both.
                Text(
                    text = name,
                    style = ZumrosType.Menu,
                    color = if (hidden) ZumrosColors.TextSecondary else ZumrosColors.TextPrimary,
                    maxLines = if (group == null) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (group != null) {
                    Text(
                        text = group,
                        style = ZumrosType.Caption,
                        color = ZumrosColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                moving -> ZumrosIcon(R.drawable.ic_move, tint = ZumrosColors.Accent, modifier = Modifier.padding(start = ZumrosDimens.SpaceS))
                hidden -> Text(
                    text = stringResource(R.string.channel_hidden),
                    style = ZumrosType.Caption,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                )
                favorite -> ZumrosIcon(
                    R.drawable.ic_star,
                    size = ZumrosDimens.IconSizeSmall,
                    tint = ZumrosColors.Accent,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                )
            }
        }
    }
}

/** On a touch screen a moved channel has buttons in place of the arrow keys. They never take focus. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoveButtons(actions: TvActions) {
    FlowRow(
        modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
    ) {
        ZumrosButton(
            text = stringResource(R.string.channel_list_move_up),
            onClick = { actions.onMoveChannel(-1) },
            modifier = Modifier.focusProperties { canFocus = false }.testTag(TAG_MOVE_UP),
        )
        ZumrosButton(
            text = stringResource(R.string.channel_list_move_down),
            onClick = { actions.onMoveChannel(+1) },
            modifier = Modifier.focusProperties { canFocus = false }.testTag(TAG_MOVE_DOWN),
        )
        ZumrosButton(
            text = stringResource(R.string.action_done),
            onClick = actions::onCloseEditor,
            primary = true,
            modifier = Modifier.focusProperties { canFocus = false }.testTag(TAG_MOVE_DONE),
        )
    }
}

@Composable
internal fun EmptyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ZumrosType.Body,
        color = ZumrosColors.TextSecondary,
        modifier = modifier.padding(ZumrosDimens.SpaceS),
    )
}

/** One line at the panel's foot. */
@Composable
private fun PanelHint(text: String) {
    Text(
        text = text,
        style = ZumrosType.Caption,
        color = ZumrosColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = ZumrosDimens.SpaceXs, top = ZumrosDimens.SpaceS),
    )
}

@StringRes
private fun watchHint(watch: WatchEntry): Int = if (watch.inRoom) R.string.watch_hint_in_room else R.string.watch_hint

@StringRes
private fun listHint(moving: Boolean, touch: Boolean): Int = when {
    moving -> R.string.channel_list_move_hint
    touch -> R.string.channel_list_hint_touch
    else -> R.string.channel_list_hint
}

@Composable
fun categoryLabel(category: Category): String = when (category) {
    Category.All -> stringResource(R.string.category_all)
    Category.Favorites -> stringResource(R.string.category_favorites)
    Category.Hidden -> stringResource(R.string.category_hidden)
    is Category.Group -> category.name
}

/**
 * In move mode Up/Down move the channel and OK ends the move. Otherwise Left opens the
 * categories, and Menu, on remotes that have it, the channel's options.
 */
private fun handleRowKey(
    event: KeyEvent,
    moving: Boolean,
    onOptions: () -> Unit,
    onLeft: (() -> Unit)?,
    onMove: (Int) -> Unit,
    onMoveDone: () -> Unit,
): Boolean {
    val down = event.type == KeyEventType.KeyDown
    val first = down && event.nativeKeyEvent.repeatCount == 0
    if (!moving) {
        return when (event.key) {
            Key.Menu -> {
                if (first) onOptions()
                true
            }

            Key.DirectionLeft -> if (onLeft != null) {
                if (first) onLeft()
                true
            } else {
                false
            }

            else -> false
        }
    }
    return when (event.key) {
        Key.DirectionUp -> {
            if (down) onMove(-1)
            true
        }

        Key.DirectionDown -> {
            if (down) onMove(+1)
            true
        }

        Key.DirectionLeft, Key.DirectionRight -> true

        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
            if (event.type == KeyEventType.KeyUp) onMoveDone()
            true
        }

        else -> false
    }
}

internal fun resolveTarget(rows: ChannelView, target: FocusTarget.Row): String? {
    if (rows.size == 0) return null
    if (target.key != null && rows.positionOf(target.key) >= 0) return target.key
    return rows.keyAt(target.fallbackPosition.coerceIn(0, rows.size - 1))
}

private fun categoryKey(category: Category): String = when (category) {
    Category.All -> "all"
    Category.Favorites -> "favorites"
    Category.Hidden -> "hidden"
    is Category.Group -> "group:${category.name}"
}

/** With five rows in view, two above the focused one keep it in the middle. */
internal const val ROWS_ABOVE_FOCUS = 2

/** Of the eight categories in view, three stand above the focused one. */
private const val CATEGORIES_ABOVE_FOCUS = 3
private const val CHANNEL_ROW = "channel"
private const val CATEGORY_ROW = "category"

const val TAG_CHANNEL_LIST = "channel-list"
const val TAG_SEARCH = "search"
const val TAG_SETTINGS = "settings"
const val TAG_CATEGORY_SELECTOR = "category-selector"
const val TAG_CATEGORY_PANEL = "category-panel"
const val TAG_MOVE_UP = "move-up"
const val TAG_MOVE_DOWN = "move-down"
const val TAG_MOVE_DONE = "move-done"

fun channelTag(key: String) = "channel:$key"

fun categoryTag(category: Category) = "category:${categoryKey(category)}"
const val TAG_WATCH_ENTRY = "watch-entry"
const val TAG_WATCH_WAITING = "watch-waiting"
