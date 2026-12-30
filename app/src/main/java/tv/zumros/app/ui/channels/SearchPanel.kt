package tv.zumros.app.ui.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.ui.ChannelGuide
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.channelDisplayName
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.KeyPad
import tv.zumros.app.ui.components.PadKey
import tv.zumros.app.ui.components.SlottedRows
import tv.zumros.app.ui.components.TypedDisplay
import tv.zumros.app.ui.components.ZumrosIcon
import tv.zumros.app.ui.components.ZumrosTextField
import tv.zumros.app.ui.components.rememberRowSlots
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.components.typedKey
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType
import java.util.Locale

/**
 * Search, in the channel panel's place. On a TV the query is typed on the panel's own key grid,
 * with the results beside it, so nothing covers them and the remote never leaves the panel; a
 * touch screen keeps a text field and the system keyboard. OK on a result plays it; holding OK
 * opens its options.
 */
@Composable
internal fun SearchPanel(
    guide: ChannelGuide,
    lineup: Lineup,
    playingKey: String?,
    focusTarget: FocusTarget,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    actions: TvActions,
    keyboard: WindowInsets,
) {
    val layout = LocalScreenLayout.current
    val inputFocus = remember { FocusRequester() }
    val rows = guide.rows
    val hasResults = rows != null && rows.size > 0
    val type: (String) -> Unit = { query -> actions.onSearchQueryChanged(query.take(MAX_QUERY_LENGTH)) }
    val space = stringResource(R.string.key_space)
    val delete = stringResource(R.string.key_delete)
    val clear = stringResource(R.string.key_clear)
    val keys = remember(space, delete, clear) { searchKeys(space = space, delete = delete, clear = clear) }

    val results: @Composable (Modifier) -> Unit = { resultsModifier ->
        Box(resultsModifier) {
            when {
                hasResults -> SearchResults(
                    rows = requireNotNull(rows),
                    lineup = lineup,
                    playingKey = playingKey,
                    focusTarget = focusTarget,
                    onFocusTaken = onFocusTaken,
                    onRowFocused = onRowFocused,
                    actions = actions,
                )

                guide.query.isBlank() -> EmptyText(stringResource(R.string.channel_list_search_prompt))
                // Still searching: the last results have gone, the new ones are a moment away.
                rows == null -> Unit
                else -> EmptyText(stringResource(R.string.channel_list_search_empty), Modifier.testTag(TAG_SEARCH_EMPTY))
            }
        }
    }

    if (layout.touch) {
        Column(
            modifier = Modifier
                .floatingPanel(compact = layout.compact, width = ZumrosDimens.ChannelPanelWidth)
                .windowInsetsPadding(keyboard)
                .testTag(TAG_SEARCH_PANEL),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        ) {
            SearchTitle()
            ZumrosTextField(
                value = guide.query,
                onValueChange = type,
                placeholder = stringResource(R.string.channel_list_search_placeholder),
                imeAction = ImeAction.Search,
                modifier = Modifier.focusRequester(inputFocus).testTag(TAG_SEARCH_FIELD),
            )
            results(Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        Column(
            modifier = Modifier
                .floatingPanel(compact = false)
                .testTag(TAG_SEARCH_PANEL)
                .onPreviewKeyEvent { event ->
                    typedKey(
                        event = event,
                        accepts = { it.isLetterOrDigit() || it == ' ' },
                        onCharacter = { type(guide.query + searchText(it.toString())) },
                        onDelete = { type(guide.query.dropLast(1)) },
                    )
                }
                .padding(ZumrosDimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
        ) {
            SearchTitle()
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL),
            ) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
                ) {
                    TypedDisplay(
                        text = guide.query,
                        placeholder = stringResource(R.string.channel_list_search_placeholder),
                        description = stringResource(R.string.search_query_description, guide.query),
                        leadingIcon = R.drawable.ic_search,
                        modifier = Modifier.testTag(TAG_SEARCH_FIELD),
                    )
                    results(Modifier.weight(1f).fillMaxWidth())
                }
                // The grid's first row stands level with the field it writes to.
                KeyPad(
                    rows = keys,
                    onKey = { pressed ->
                        when (pressed.id) {
                            KEY_SPACE -> if (guide.query.isNotEmpty() && !guide.query.endsWith(' ')) type(guide.query + ' ')
                            KEY_DELETE -> type(guide.query.dropLast(1))
                            KEY_CLEAR -> type("")
                            else -> type(guide.query + searchText(pressed.id))
                        }
                    },
                    firstKeyFocus = inputFocus,
                    modifier = Modifier.padding(top = ZumrosDimens.SpaceXs).testTag(TAG_SEARCH_KEYS),
                )
            }
        }
    }

    // Search opens on its way in; a channel to return to that is no longer a result goes there too.
    LaunchedEffect(focusTarget, hasResults) {
        if (focusTarget == FocusTarget.SearchInput || focusTarget is FocusTarget.Row && !hasResults) {
            requestSafely(inputFocus)
            onFocusTaken()
        }
    }
}

@Composable
private fun SearchTitle() {
    Text(text = stringResource(R.string.search_title), style = ZumrosType.Title, color = ZumrosColors.TextPrimary)
}

@Composable
private fun SearchResults(
    rows: ChannelView,
    lineup: Lineup,
    playingKey: String?,
    focusTarget: FocusTarget,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    actions: TvActions,
) {
    val layout = LocalScreenLayout.current
    val targetKey = (focusTarget as? FocusTarget.Row)?.let { target -> resolveTarget(rows, target) }
    val listState = rememberLazyListState()
    val rowFocus = remember { FocusRequester() }
    val slots = rememberRowSlots(
        row = ZumrosDimens.SearchResultHeight,
        gap = ZumrosDimens.ActionRowGap,
        edge = ZumrosDimens.ListEdge,
        rowsAbove = ROWS_ABOVE_FOCUS,
    )
    // The channel panel's width has no room for a category beside a name.
    val showGroup = layout.compact || !layout.touch

    LaunchedEffect(targetKey, rows) {
        val position = targetKey?.let(rows::positionOf) ?: return@LaunchedEffect
        if (position >= 0) listState.scrollToItem((position - ROWS_ABOVE_FOCUS).coerceAtLeast(0))
    }

    SlottedRows(slots) { wholeRows ->
        ResultRows(rows, lineup, playingKey, targetKey, showGroup, listState, rowFocus, onFocusTaken, onRowFocused, actions, wholeRows)
    }
}

@Composable
private fun ResultRows(
    rows: ChannelView,
    lineup: Lineup,
    playingKey: String?,
    targetKey: String?,
    showGroup: Boolean,
    listState: LazyListState,
    rowFocus: FocusRequester,
    onFocusTaken: () -> Unit,
    onRowFocused: (key: String, position: Int) -> Unit,
    actions: TvActions,
    modifier: Modifier,
) {
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.ActionRowGap),
        contentPadding = PaddingValues(ZumrosDimens.ListEdge),
        modifier = modifier.testTag(TAG_SEARCH_RESULTS),
    ) {
        items(count = rows.size, key = { rows.keyAt(it) }, contentType = { RESULT_ROW }) { position ->
            val index = rows.indexAt(position)
            val channel = lineup.playlist.channels[index]
            val number = lineup.numberAt(index)
            val playing = channel.key == playingKey
            val favorite = lineup.isFavorite(index)
            val isTarget = channel.key == targetKey
            val state = listOfNotNull(
                stringResource(R.string.channel_playing).takeIf { playing },
                stringResource(R.string.channel_favorite).takeIf { favorite },
            ).joinToString()
            FocusCard(
                onClick = { actions.onChannelSelected(channel.key) },
                onLongClick = { actions.onChannelOptions(channel.key) },
                container = ZumrosColors.Transparent,
                modifier = (if (isTarget) Modifier.focusRequester(rowFocus) else Modifier)
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.Menu) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            actions.onChannelOptions(channel.key)
                        }
                        true
                    }
                    .onFocusChanged { if (it.isFocused) onRowFocused(channel.key, position) }
                    .fillMaxWidth()
                    .height(ZumrosDimens.SearchResultHeight)
                    .testTag(channelTag(channel.key))
                    .semantics { if (state.isNotEmpty()) stateDescription = state },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = ZumrosDimens.SpaceSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = number.toString(),
                        style = ZumrosType.Label,
                        color = if (playing) ZumrosColors.Accent else ZumrosColors.TextSecondary,
                        maxLines = 1,
                        modifier = Modifier.width(ZumrosDimens.ChannelNumberWidth),
                    )
                    Text(
                        text = channelDisplayName(channel.name, number),
                        style = ZumrosType.Menu,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (showGroup && channel.group != null) {
                        Text(
                            text = channel.group,
                            style = ZumrosType.Caption,
                            color = ZumrosColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.padding(start = ZumrosDimens.SpaceS).widthIn(max = ZumrosDimens.SearchGroupWidth),
                        )
                    }
                    // The star's place is kept on every row, so the categories end in one line.
                    Box(Modifier.padding(start = ZumrosDimens.SpaceS).size(ZumrosDimens.IconSizeSmall)) {
                        if (favorite) ZumrosIcon(R.drawable.ic_star, size = ZumrosDimens.IconSizeSmall, tint = ZumrosColors.Accent)
                    }
                }
            }
            if (isTarget) {
                LaunchedEffect(Unit) {
                    requestSafely(rowFocus)
                    onFocusTaken()
                }
            }
        }
    }
}

private const val KEY_SPACE = "space"
private const val KEY_DELETE = "delete"
private const val KEY_CLEAR = "clear"
private const val RESULT_ROW = "result"

/** Longer than any channel name worth typing with a remote. */
private const val MAX_QUERY_LENGTH = 40

private val TURKISH = Locale.forLanguageTag("tr")

/**
 * What a key writes: the keys show capitals, the field reads in lower case as the owner's
 * reference draws it, and the Turkish I and İ each keep their own small letter.
 */
internal fun searchText(typed: String): String = typed.lowercase(TURKISH)

/** The Turkish alphabet in its own order, then the letters it lacks, then the digits. */
internal val LETTER_ROWS = listOf("ABCÇDEF", "GĞHIİJK", "LMNOÖPR", "SŞTUÜVY", "ZQWX123", "4567890")

private fun searchKeys(space: String, delete: String, clear: String): List<List<PadKey>> =
    LETTER_ROWS.map { row -> row.map { PadKey(id = it.toString(), label = it.toString()) } } + listOf(
        listOf(
            PadKey(id = KEY_SPACE, label = space, span = 3),
            PadKey(id = KEY_DELETE, icon = R.drawable.ic_backspace, span = 2, description = delete),
            PadKey(id = KEY_CLEAR, label = clear, span = 2),
        ),
    )

const val TAG_SEARCH_PANEL = "search-panel"
const val TAG_SEARCH_FIELD = "search-field"
const val TAG_SEARCH_KEYS = "search-keys"
const val TAG_SEARCH_RESULTS = "search-results"
const val TAG_SEARCH_EMPTY = "search-empty"
