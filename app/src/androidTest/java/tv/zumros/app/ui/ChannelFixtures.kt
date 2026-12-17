package tv.zumros.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelSearch
import tv.zumros.app.core.channels.Lineup
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playlist.Channel
import tv.zumros.app.core.playlist.Playlist
import tv.zumros.app.ui.channels.ChannelBrowser
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.theme.ZumrosTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** Synthetic channels "Channel 1" to "Channel [count]", each in the category [group] names. */
internal fun testChannels(count: Int, group: (Int) -> String? = { "Group" }): List<Channel> = (1..count).map { n ->
    Channel(
        key = "id:ch$n",
        number = n,
        name = "Channel $n",
        group = group(n),
        logoUrl = null,
        streamUrl = "https://live.example.com/$n.m3u8",
        tvgId = "ch$n",
        tvgName = null,
        userAgent = null,
        referrer = null,
        drmProtected = false,
    )
}

internal fun lineupOf(channels: List<Channel>): Lineup =
    Lineup.build(Playlist(channels, epgUrls = emptyList(), skippedEntries = 0, truncated = false))

internal fun guideOf(
    lineup: Lineup,
    category: Category = Category.All,
    editor: ChannelEditor? = null,
    categoriesOpen: Boolean = false,
) = ChannelGuide(
    lineup = lineup,
    categories = lineup.categories(),
    category = category,
    rows = lineup.view(category),
    editor = editor,
    categoriesOpen = categoriesOpen,
)

internal fun hasTestTagStartingWith(prefix: String) =
    SemanticsMatcher("test tag starting with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }

/** The 1080p canvas the TV layout is designed on, whatever screen the test runs on. */
internal val TV_CANVAS_WIDTH = 960.dp
internal val TV_CANVAS_HEIGHT = 540.dp
internal const val TV_CANVAS = "tv-canvas"

/** The channel list on the TV canvas, over nothing; [harness] keeps its state as the app would. */
internal fun ComposeContentTestRule.showChannelBrowser(
    harness: GuideHarness,
    playingKey: String?,
    keyboard: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    setContent {
        ZumrosTheme {
            Box(Modifier.requiredSize(TV_CANVAS_WIDTH, TV_CANVAS_HEIGHT).testTag(TV_CANVAS)) {
                ChannelBrowser(harness.guide, playingKey, notice = null, actions = harness, keyboard = keyboard)
            }
        }
    }
    waitForIdle()
}

/** One press at a time, as from a remote: the screen recomposes and focus settles before the next key. */
internal fun ComposeTestRule.press(vararg keys: Remote) = pressKeys(keys.map { it.key })

/** As [press], for keys a remote does not have. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.pressKeys(keys: List<Key>) {
    for (key in keys) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }
}

/** The Back key: the Activity hands it to `MainViewModel`, which closes the innermost thing open. */
internal fun ComposeTestRule.back(harness: GuideHarness) {
    runOnIdle { harness.onBack() }
    waitForIdle()
}

/**
 * Whether the element tagged [tag] draws the focus border: rose gold where a card's border
 * crosses the row of pixels through its middle, at its left and at its right. It is read from
 * the screen, because an element that holds focus and draws nothing looks the same to the
 * semantics tree. Not for a primary button, whose outline at rest is rose gold too.
 */
internal fun ComposeTestRule.drawsFocusBorder(tag: String): Boolean {
    val bounds = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    val pixels = onRoot().captureToImage().toPixelMap()
    val border = with(density) { ZumrosDimens.FocusBorder.toPx() }
    // The focused scale draws the border outside the bounds the element is laid out in.
    val grown = bounds.width * (ZumrosMotion.FOCUSED_SCALE - 1f) / 2f
    val row = bounds.center.y.roundToInt().coerceIn(0, pixels.height - 1)
    fun roseGoldFrom(start: Float, end: Float) = (start.roundToInt()..end.roundToInt())
        .any { x -> x in 0 until pixels.width && pixels[x, row].isRoseGold() }
    return roseGoldFrom(bounds.left - grown - border, bounds.left + border) &&
        roseGoldFrom(bounds.right - border, bounds.right + grown + border)
}

/**
 * Whether the element tagged [tag] is filled with rose gold, as a focused primary button is:
 * read inside its left edge, past the border and short of its text, on the row through its middle.
 */
internal fun ComposeTestRule.fillsWithRoseGold(tag: String): Boolean {
    val bounds = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    val pixels = onRoot().captureToImage().toPixelMap()
    val inside = with(density) { (ZumrosDimens.FocusBorder + ZumrosDimens.SpaceS).toPx() }
    val x = (bounds.left + inside).roundToInt().coerceIn(0, pixels.width - 1)
    val y = bounds.center.y.roundToInt().coerceIn(0, pixels.height - 1)
    return pixels[x, y].isRoseGold()
}

private const val COLOUR_TOLERANCE = 0.06f

private fun Color.isRoseGold(): Boolean {
    val accent = ZumrosColors.Accent
    return abs(red - accent.red) < COLOUR_TOLERANCE &&
        abs(green - accent.green) < COLOUR_TOLERANCE &&
        abs(blue - accent.blue) < COLOUR_TOLERANCE
}

/**
 * The rows of a list moved with the D-pad that are in view, found by their tags' [tagPrefix].
 * Such a list shows whole rows only, so a row cut by the list's edge fails the test.
 */
internal fun ComposeTestRule.wholeRowsInView(tagPrefix: String, rowHeight: Dp): List<SemanticsNode> {
    val full = with(density) { rowHeight.toPx() }
    // A lazy list also holds rows it has composed ahead and not placed.
    val shown = onAllNodes(hasTestTagStartingWith(tagPrefix)).fetchSemanticsNodes()
        .filter { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }
    shown.forEach { row ->
        val tag = row.config.getOrNull(SemanticsProperties.TestTag)
        assertTrue("row $tag is cut: ${row.boundsInRoot}, a whole row is $full px", row.boundsInRoot.height >= full - 1f)
    }
    return shown
}

/**
 * The channel list's state as `MainViewModel` keeps it, so the list recomposes between key
 * presses as it does in the app: the categories open and close, a category or a search shows
 * its rows, a channel's dialog opens and closes, and Back closes the innermost of them. What
 * the list asked for is recorded for the tests to check.
 */
internal class GuideHarness(private val lineup: Lineup, initial: ChannelGuide = guideOf(lineup)) : NoOpActions() {
    var guide by mutableStateOf(initial)
    private val search = ChannelSearch()

    val selected = mutableListOf<String>()
    val optionsOpened = mutableListOf<String>()
    val categoriesChosen = mutableListOf<Category>()
    val queries = mutableListOf<String>()
    val favoriteToggled = mutableListOf<String>()
    val hiddenToggled = mutableListOf<String>()
    val moves = mutableListOf<Int>()
    val moveStarted = mutableListOf<String>()
    val numberingStarted = mutableListOf<String>()
    val numbersTyped = mutableListOf<String>()
    val infoShown = mutableListOf<String>()
    val resetRequested = mutableListOf<String>()
    val backupsOpened = mutableListOf<String>()
    val linked = mutableListOf<Pair<String, String>>()
    val removed = mutableListOf<Pair<String, StreamBackup>>()
    val addressStarted = mutableListOf<String>()
    var categoriesOpened = 0
    var searchOpened = 0
    var settingsOpened = 0
    var editorClosed = 0
    var numberSubmitted = 0
    var resetConfirmed = 0
    var backPressed = 0

    override fun onChannelSelected(key: String) {
        selected += key
    }

    override fun onOpenCategories() {
        categoriesOpened++
        if (guide.editor == null) guide = guide.copy(categoriesOpen = true)
    }

    override fun onCategorySelected(category: Category) {
        categoriesChosen += category
        guide = guideOf(lineup, category)
    }

    override fun onOpenSearch() {
        searchOpened++
        guide = guide.copy(searching = true, query = "", rows = null, editor = null, categoriesOpen = false)
    }

    override fun onSearchQueryChanged(query: String) {
        queries += query
        if (guide.searching) guide = guide.copy(query = query, rows = search.find(lineup, query))
    }

    override fun onOpenSettings() {
        settingsOpened++
    }

    override fun onChannelOptions(key: String) {
        optionsOpened += key
        guide = guide.copy(editor = ChannelEditor.Options(key))
    }

    override fun onCloseEditor() {
        editorClosed++
        guide = guide.copy(editor = null)
    }

    override fun onBack() {
        backPressed++
        guide = when {
            guide.editor != null -> guide.copy(editor = null)
            guide.categoriesOpen -> guide.copy(categoriesOpen = false)
            guide.searching -> guideOf(lineup, guide.category)
            else -> guide
        }
    }

    override fun onToggleFavorite(key: String) {
        favoriteToggled += key
    }

    override fun onToggleHidden(key: String) {
        hiddenToggled += key
    }

    override fun onStartMove(key: String) {
        moveStarted += key
        guide = guide.copy(editor = ChannelEditor.Moving(key))
    }

    override fun onMoveChannel(delta: Int) {
        moves += delta
    }

    override fun onStartNumbering(key: String) {
        numberingStarted += key
        guide = guide.copy(editor = ChannelEditor.Numbering(key))
    }

    override fun onNumberTextChanged(text: String) {
        numbersTyped += text
        val numbering = guide.editor as? ChannelEditor.Numbering ?: return
        guide = guide.copy(editor = numbering.copy(text = text))
    }

    override fun onNumberSubmit() {
        numberSubmitted++
    }

    override fun onShowChannelInfo(key: String) {
        infoShown += key
        guide = guide.copy(editor = ChannelEditor.Info(key))
    }

    override fun onResetNumberingRequested(key: String) {
        resetRequested += key
    }

    override fun onResetNumberingConfirmed() {
        resetConfirmed++
    }

    override fun onOpenBackups(key: String) {
        backupsOpened += key
    }

    override fun onLinkBackup(key: String, backupKey: String) {
        linked += key to backupKey
    }

    override fun onRemoveBackup(key: String, backup: StreamBackup) {
        removed += key to backup
    }

    override fun onStartBackupAddress(key: String) {
        addressStarted += key
    }
}
