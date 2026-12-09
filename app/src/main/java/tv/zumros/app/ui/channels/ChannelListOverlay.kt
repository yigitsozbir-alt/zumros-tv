package tv.zumros.app.ui.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.ui.ChannelEditor
import tv.zumros.app.ui.ChannelGuide
import tv.zumros.app.ui.PlaylistNotice
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.playlistNoticeText
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosShapes

private const val CHANNEL_ROW = "channel-row"
private const val CATEGORY_ROW = "category-row"
private const val ROWS_ABOVE_FOCUS = 3

/** Where focus goes next in the list. A row target falls back to [fallbackPosition] when its channel is gone. */
private sealed interface FocusTarget {
    data class Row(val key: String?, val fallbackPosition: Int = 0) : FocusTarget
    data object SearchField : FocusTarget
    data object SelectedCategory : FocusTarget
    data object None : FocusTarget
}

/** What the list remembers about focus without recomposing: the last focused row, and where Back from search returns. */
private class FocusMemory {
    var rowKey: String? = null
    var rowPosition = 0
    var beforeSearch: FocusTarget.Row? = null
}

/**
 * Channel sidebar over the playing video: a narrow, translucent panel on the left that holds
 * the categories and the chosen category's channels, both in lineup order. The rest of the
 * screen stays video. It opens focused on the playing channel; focus is restored by channel
 * key, never by position. A channel's editor opens as a panel of its own beside the sidebar,
 * and while it is open only the editor can take focus.
 */
@Composable
fun ChannelListOverlay(
    guide: ChannelGuide,
    playingKey: String?,
    notice: PlaylistNotice?,
    canRefresh: Boolean,
    refreshing: Boolean,
    actions: TvActions,
    modifier: Modifier = Modifier,
) {
    val lineup = guide.lineup ?: return
    val editor = guide.editor
    val listFocusable = editor == null
    val changePlaylistFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    var focusTarget by remember { mutableStateOf<FocusTarget>(FocusTarget.Row(playingKey)) }
    val memory = remember { FocusMemory() }

    // Back from search returns to the channel focused before it opened, by key, also when the
    // rows were rebuilt meanwhile. A target chosen as search closed (a category, a move) wins.
    LaunchedEffect(guide.searching) {
        if (guide.searching) return@LaunchedEffect
        val back = memory.beforeSearch ?: return@LaunchedEffect
        memory.beforeSearch = null
        val target = focusTarget
        if (guide.editor == null && (target == FocusTarget.None || target == FocusTarget.SearchField)) focusTarget = back
    }

    // Focus returns to the edited channel, or to its old place if it left the list (hidden).
    var openEditor by remember { mutableStateOf<ChannelEditor?>(null) }
    var editorPosition by remember { mutableIntStateOf(0) }
    LaunchedEffect(editor) {
        val closed = openEditor
        openEditor = editor
        if (editor != null && closed == null) editorPosition = guide.rows?.positionOf(editor.key)?.coerceAtLeast(0) ?: 0
        if (editor is ChannelEditor.Moving && closed !is ChannelEditor.Moving) {
            focusTarget = FocusTarget.Row(editor.key, editorPosition)
        } else if (editor == null && closed != null && closed !is ChannelEditor.Moving) {
            focusTarget = FocusTarget.Row(closed.key, editorPosition)
        }
    }

    // Widths are shares of the screen, so the sidebar stays narrow whatever the display.
    Row(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .testTag(TAG_CHANNEL_LIST)
                .fillMaxWidth(ZumrosDimens.SIDEBAR_WIDTH_FRACTION)
                .fillMaxHeight()
                .background(ZumrosColors.Scrim)
                .padding(
                    start = ZumrosDimens.SafeHorizontal,
                    end = ZumrosDimens.SpaceS,
                    top = ZumrosDimens.SafeVertical,
                    bottom = ZumrosDimens.SafeVertical,
                ),
        ) {
            Header(
                guide = guide,
                canRefresh = canRefresh,
                refreshing = refreshing,
                focusable = listFocusable,
                changePlaylistFocus = changePlaylistFocus,
                actions = actions,
            )
            if (notice != null) {
                Text(
                    text = playlistNoticeText(notice, lineup.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
                )
            }
            Spacer(Modifier.height(ZumrosDimens.SpaceM))
            Row(Modifier.weight(1f)) {
                CategoryColumn(
                    modifier = Modifier.weight(ZumrosDimens.CATEGORY_RAIL_WEIGHT),
                    guide = guide,
                    focusable = listFocusable,
                    takeFocus = focusTarget == FocusTarget.SelectedCategory,
                    onFocusTaken = { focusTarget = FocusTarget.None },
                    onSearch = {
                        if (!guide.searching) {
                            memory.beforeSearch = FocusTarget.Row(memory.rowKey ?: playingKey, memory.rowPosition)
                        }
                        focusTarget = FocusTarget.SearchField
                        actions.onOpenSearch()
                    },
                    onCategory = { category ->
                        focusTarget = FocusTarget.Row(key = null)
                        actions.onCategorySelected(category)
                    },
                )
                Spacer(Modifier.width(ZumrosDimens.SpaceS))
                Column(Modifier.weight(ZumrosDimens.CHANNEL_COLUMN_WEIGHT).fillMaxHeight()) {
                    if (guide.searching) {
                        ZumrosTextField(
                            value = guide.query,
                            onValueChange = actions::onSearchQueryChanged,
                            placeholder = stringResource(R.string.channel_list_search_placeholder),
                            imeAction = ImeAction.Search,
                            modifier = Modifier
                                .focusRequester(searchFocus)
                                .focusProperties { canFocus = listFocusable }
                                .testTag(TAG_SEARCH_FIELD),
                        )
                        Spacer(Modifier.height(ZumrosDimens.SpaceS))
                    }
                    val rows = guide.rows
                    if (rows == null || rows.size == 0) {
                        EmptyListText(guide)
                    } else {
                        key(guide.category, guide.searching) {
                            ChannelRows(
                                rows = rows,
                                lineup = lineup,
                                playingKey = playingKey,
                                editor = editor,
                                listFocusable = listFocusable,
                                focusTarget = focusTarget,
                                onFocusTaken = { focusTarget = FocusTarget.None },
                                onRowFocused = { key, position ->
                                    memory.rowKey = key
                                    memory.rowPosition = position
                                },
                                upTarget = if (guide.searching) searchFocus else changePlaylistFocus,
                                actions = actions,
                            )
                        }
                    }
                }
            }
            Text(
                text = stringResource(if (editor is ChannelEditor.Moving) R.string.channel_list_move_hint else R.string.channel_list_hint),
                style = MaterialTheme.typography.bodySmall,
                color = ZumrosColors.TextSecondary,
                modifier = Modifier.padding(top = ZumrosDimens.SpaceS),
            )
        }

        if (editor != null && editor !is ChannelEditor.Moving) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(start = ZumrosDimens.SpaceM, top = ZumrosDimens.SafeVertical, bottom = ZumrosDimens.SafeVertical),
                contentAlignment = Alignment.CenterStart,
            ) {
                ChannelEditorPanel(
                    editor = editor,
                    lineup = lineup,
                    actions = actions,
                    modifier = Modifier.fillMaxWidth(ZumrosDimens.EDITOR_WIDTH_FRACTION),
                )
            }
        }
    }

    // Targets outside the channel rows: the search field, or the category when it has no channels.
    LaunchedEffect(focusTarget, guide.rows?.size, guide.searching) {
        val target = focusTarget
        val empty = (guide.rows?.size ?: 0) == 0
        when {
            target == FocusTarget.SearchField && guide.searching -> {
                requestSafely(searchFocus)
                focusTarget = FocusTarget.None
            }

            target is FocusTarget.Row && empty && guide.searching -> {
                requestSafely(searchFocus)
                focusTarget = FocusTarget.None
            }

            target is FocusTarget.Row && empty -> {
                focusTarget = FocusTarget.SelectedCategory
            }
        }
    }
}

@Composable
private fun Header(
    guide: ChannelGuide,
    canRefresh: Boolean,
    refreshing: Boolean,
    focusable: Boolean,
    changePlaylistFocus: FocusRequester,
    actions: TvActions,
) {
    val count = guide.rows?.size ?: 0
    val label = if (guide.searching) stringResource(R.string.channel_list_search) else categoryLabel(guide.category)
    Text(
        text = stringResource(R.string.channel_list_title),
        style = MaterialTheme.typography.headlineSmall,
        color = ZumrosColors.TextPrimary,
    )
    Text(
        text = stringResource(
            R.string.channel_list_subtitle,
            label,
            pluralStringResource(R.plurals.channel_list_count, count, count),
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = ZumrosColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(ZumrosDimens.SpaceS))
    // The sidebar is narrow, so the buttons get a row of their own under the title.
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        if (canRefresh) {
            ZumrosButton(
                text = stringResource(if (refreshing) R.string.channel_list_refreshing else R.string.channel_list_refresh),
                onClick = actions::onRefreshPlaylist,
                modifier = Modifier
                    .focusProperties { canFocus = focusable }
                    .testTag(TAG_REFRESH),
            )
        }
        ZumrosButton(
            text = stringResource(R.string.channel_list_change_playlist),
            onClick = actions::onOpenImport,
            modifier = Modifier
                .focusRequester(changePlaylistFocus)
                .focusProperties { canFocus = focusable }
                .testTag(TAG_CHANGE_PLAYLIST),
        )
    }
}

@Composable
private fun CategoryColumn(
    guide: ChannelGuide,
    focusable: Boolean,
    takeFocus: Boolean,
    onFocusTaken: () -> Unit,
    onSearch: () -> Unit,
    onCategory: (Category) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val selectedFocus = remember { FocusRequester() }
    // Item 0 is Search. The selected category composes only in view, so scroll there before it takes focus.
    val selectedItem = if (guide.searching) -1 else guide.categories.indexOfFirst { it.category == guide.category } + 1
    LaunchedEffect(takeFocus, selectedItem) {
        if (!takeFocus || selectedItem <= 0) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == selectedItem }) listState.scrollToItem(selectedItem)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs),
        contentPadding = PaddingValues(top = ZumrosDimens.SpaceXs, bottom = ZumrosDimens.SpaceS),
    ) {
        item(key = "search", contentType = CATEGORY_ROW) {
            CategoryItem(
                label = stringResource(R.string.channel_list_search),
                count = null,
                selected = guide.searching,
                focusable = focusable,
                onClick = onSearch,
                modifier = Modifier.testTag(TAG_SEARCH),
            )
        }
        items(guide.categories, key = { categoryKey(it.category) }, contentType = { CATEGORY_ROW }) { entry ->
            val selected = !guide.searching && entry.category == guide.category
            CategoryItem(
                label = categoryLabel(entry.category),
                count = entry.count,
                selected = selected,
                focusable = focusable,
                onClick = { onCategory(entry.category) },
                modifier = (if (selected) Modifier.focusRequester(selectedFocus) else Modifier)
                    .testTag(categoryTag(entry.category)),
            )
            if (selected && takeFocus) {
                LaunchedEffect(Unit) {
                    requestSafely(selectedFocus)
                    onFocusTaken()
                }
            }
        }
    }
}

@Composable
private fun CategoryItem(
    label: String,
    count: Int?,
    selected: Boolean,
    focusable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .focusProperties { canFocus = focusable }
            .fillMaxWidth()
            .semantics { this.selected = selected },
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
        Row(
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                )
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
    listFocusable: Boolean,
    focusTarget: FocusTarget,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    upTarget: FocusRequester,
    actions: TvActions,
) {
    val targetKey = (focusTarget as? FocusTarget.Row)?.let { target -> resolveTarget(rows, target) }
    val initialPosition = remember { targetKey?.let(rows::positionOf)?.coerceAtLeast(0) ?: 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialPosition - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    val rowFocus = remember { FocusRequester() }
    val movingKey = (editor as? ChannelEditor.Moving)?.key

    // A row composes only once it is in view; scroll it there before asking it to take focus.
    val keepInView = targetKey ?: movingKey
    LaunchedEffect(keepInView, rows) {
        val position = keepInView?.let(rows::positionOf) ?: return@LaunchedEffect
        if (position < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val fullyVisible = visible.drop(1).dropLast(1).any { it.index == position }
        if (!fullyVisible) listState.scrollToItem((position - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs),
        contentPadding = PaddingValues(top = ZumrosDimens.SpaceXs, bottom = ZumrosDimens.SpaceS),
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
                editing = !moving && editor?.key == channel.key,
                focusable = listFocusable || moving,
                onClick = { actions.onChannelSelected(channel.key) },
                onOptions = { actions.onChannelOptions(channel.key) },
                onMove = actions::onMoveChannel,
                onMoveDone = actions::onCloseEditor,
                modifier = Modifier
                    .then(if (isTarget) Modifier.focusRequester(rowFocus) else Modifier)
                    .then(if (position == 0) Modifier.focusProperties { up = upTarget } else Modifier)
                    .onFocusChanged { if (it.isFocused) onRowFocused(channel.key, position) },
            )
            if (isTarget) {
                LaunchedEffect(Unit) {
                    requestSafely(rowFocus)
                    onFocusTaken()
                }
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    number: Int,
    playing: Boolean,
    favorite: Boolean,
    hidden: Boolean,
    moving: Boolean,
    editing: Boolean,
    focusable: Boolean,
    onClick: () -> Unit,
    onOptions: () -> Unit,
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
    Surface(
        onClick = onClick,
        onLongClick = onOptions,
        modifier = modifier
            .focusProperties { canFocus = focusable }
            .onPreviewKeyEvent { event -> handleRowKey(event, moving, onOptions, onMove, onMoveDone) }
            .fillMaxWidth()
            .testTag(channelTag(channel.key))
            .semantics { if (state.isNotEmpty()) stateDescription = state },
        shape = ClickableSurfaceDefaults.shape(shape = ZumrosShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (editing) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent,
            contentColor = ZumrosColors.TextPrimary,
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
        Row(
            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceS, vertical = ZumrosDimens.SpaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(ZumrosDimens.PlayingMarkerWidth)
                    .height(ZumrosDimens.PlayingMarkerHeight)
                    .background(if (playing) ZumrosColors.Accent else ZumrosColors.Transparent, ZumrosShapes.Panel),
            )
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing) ZumrosColors.Accent else ZumrosColors.TextSecondary,
                maxLines = 1,
                modifier = Modifier
                    .padding(start = ZumrosDimens.SpaceS)
                    .width(ZumrosDimens.ChannelNumberWidth),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = channelDisplayName(channel.name, number),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channel.group != null) {
                    Text(
                        text = channel.group,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZumrosColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val badge = when {
                moving -> MOVE_ARROWS
                hidden -> stringResource(R.string.channel_hidden)
                favorite -> FAVORITE_STAR
                else -> null
            }
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZumrosColors.TextSecondary,
                    modifier = Modifier.padding(start = ZumrosDimens.SpaceS),
                )
            }
        }
    }
}

@Composable
private fun EmptyListText(guide: ChannelGuide) {
    val text = when {
        guide.searching && guide.query.isBlank() -> stringResource(R.string.channel_list_search_prompt)
        guide.searching && guide.rows == null -> return
        guide.searching -> stringResource(R.string.channel_list_search_empty)
        guide.category == Category.Favorites -> stringResource(R.string.channel_list_favorites_empty)
        else -> return
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = ZumrosColors.TextSecondary,
        modifier = Modifier.padding(ZumrosDimens.SpaceS),
    )
}

@Composable
fun categoryLabel(category: Category): String = when (category) {
    Category.All -> stringResource(R.string.category_all)
    Category.Favorites -> stringResource(R.string.category_favorites)
    Category.Hidden -> stringResource(R.string.category_hidden)
    is Category.Group -> category.name
}

/** In move mode Up/Down move the channel and OK ends the move; otherwise Menu opens the channel's options. */
private fun handleRowKey(
    event: KeyEvent,
    moving: Boolean,
    onOptions: () -> Unit,
    onMove: (Int) -> Unit,
    onMoveDone: () -> Unit,
): Boolean {
    val down = event.type == KeyEventType.KeyDown
    if (!moving) {
        if (event.key != Key.Menu) return false
        if (down && event.nativeKeyEvent.repeatCount == 0) onOptions()
        return true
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

private fun resolveTarget(rows: ChannelView, target: FocusTarget.Row): String? {
    if (rows.size == 0) return null
    if (target.key != null && rows.positionOf(target.key) >= 0) return target.key
    return rows.keyAt(target.fallbackPosition.coerceIn(0, rows.size - 1))
}

/** A target that left composition meanwhile is not worth a crash; focus then stays where it is. */
internal fun requestSafely(requester: FocusRequester) {
    try {
        requester.requestFocus()
    } catch (e: IllegalStateException) {
        // Not attached: nothing to focus.
    }
}

private fun categoryKey(category: Category): String = when (category) {
    Category.All -> "all"
    Category.Favorites -> "favorites"
    Category.Hidden -> "hidden"
    is Category.Group -> "group:${category.name}"
}

private const val FAVORITE_STAR = "★"
private const val MOVE_ARROWS = "▲▼"

const val TAG_CHANNEL_LIST = "channel-list"
const val TAG_CHANGE_PLAYLIST = "change-playlist"
const val TAG_REFRESH = "refresh-playlist"
const val TAG_SEARCH = "search"
const val TAG_SEARCH_FIELD = "search-field"

fun channelTag(key: String) = "channel:$key"

fun categoryTag(category: Category) = "category:${categoryKey(category)}"
