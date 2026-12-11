package tv.zumros.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.data.settings.AspectMode
import tv.zumros.app.ui.DeviceFacts
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.SettingsSection
import tv.zumros.app.ui.TvActions
import tv.zumros.app.ui.TvUiState
import tv.zumros.app.ui.components.ActionRow
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.SlottedRows
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.components.rememberRowSlots
import tv.zumros.app.ui.components.requestSafely
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/**
 * Settings, a screen of its own over the playing channel: the sections at the left, the chosen
 * section's rows beside them. Only what works is here. The screen is opaque, so the picture
 * rests while it is open; the stream itself is not touched.
 *
 * With the remote, Up and Down walk the sections and the one in focus is the one shown; OK or
 * Right moves into its rows, Left comes back, and Back closes the settings. Upright on a phone
 * the sections are a row of tabs above the rows.
 */
@Composable
fun SettingsScreen(state: TvUiState, actions: TvActions, modifier: Modifier = Modifier) {
    val layout = LocalScreenLayout.current
    val section = state.settings.section
    val sections = SettingsSection.entries
    val navFocus = remember { sections.associateWith { FocusRequester() } }
    val firstRow = remember { FocusRequester() }
    val entries = sectionEntries(state, actions)

    val navItems: @Composable (Modifier) -> Unit = { itemModifier ->
        sections.forEachIndexed { index, entry ->
            NavItem(
                label = stringResource(sectionTitle(entry)),
                selected = entry == section,
                // A tap shows the section; with the remote, focus already has, and OK moves into it.
                onClick = {
                    actions.onSettingsSection(entry)
                    if (!layout.touch) requestSafely(firstRow)
                },
                modifier = itemModifier
                    .focusRequester(navFocus.getValue(entry))
                    .onFocusChanged { if (it.isFocused) actions.onSettingsSection(entry) }
                    .focusProperties {
                        left = FocusRequester.Cancel
                        if (index == 0) up = FocusRequester.Cancel
                        if (index == sections.lastIndex) down = FocusRequester.Cancel
                    }
                    .testTag(settingsSectionTag(entry)),
            )
        }
    }
    val rows: @Composable (Modifier) -> Unit = { rowsModifier ->
        // A section opens at its top, wherever the last one was left.
        key(section) {
            SectionRows(
                entries = entries,
                firstRow = firstRow,
                modifier = rowsModifier.onPreviewKeyEvent { event ->
                    if (event.key != Key.DirectionLeft) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) requestSafely(navFocus.getValue(section))
                    true
                },
            )
        }
    }

    Box(
        modifier = modifier
            .testTag(TAG_SETTINGS_SCREEN)
            .fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Background)
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier),
    ) {
        if (layout.compact) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
            ) {
                ScreenTitle()
                Spacer(Modifier.height(ZumrosDimens.SpaceM))
                // All the sections stay in sight: what does not fit beside the others goes below them.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                    verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
                ) {
                    navItems(Modifier)
                }
                Spacer(Modifier.height(ZumrosDimens.SpaceM))
                rows(Modifier.weight(1f).fillMaxWidth())
            }
        } else {
            val inset = if (layout.touch) layout.marginHorizontal else ZumrosDimens.SettingsInsetHorizontal
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = inset,
                        end = inset,
                        top = if (layout.touch) layout.marginVertical else ZumrosDimens.SettingsInsetTop,
                        bottom = layout.marginVertical,
                    ),
            ) {
                ScreenTitle(Modifier.padding(horizontal = ZumrosDimens.SpaceS))
                Spacer(Modifier.height(ZumrosDimens.SpaceL))
                Row(Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .width(ZumrosDimens.SettingsNavWidth)
                            .onPreviewKeyEvent { event ->
                                if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown) requestSafely(firstRow)
                                true
                            },
                        verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
                    ) {
                        navItems(Modifier.fillMaxWidth().height(ZumrosDimens.SettingsNavItemHeight))
                    }
                    Spacer(Modifier.width(ZumrosDimens.SettingsPaneGap))
                    Column(Modifier.widthIn(max = ZumrosDimens.SettingsPaneWidth).fillMaxHeight()) {
                        // As tall as a menu entry, so the section's name lines up with the first of them.
                        Box(Modifier.height(ZumrosDimens.SettingsNavItemHeight), contentAlignment = Alignment.CenterStart) {
                            Text(
                                text = stringResource(sectionTitle(section)),
                                style = ZumrosType.Title,
                                color = ZumrosColors.TextPrimary,
                                maxLines = 1,
                                modifier = Modifier
                                    .padding(start = ZumrosDimens.SpaceM)
                                    .testTag(TAG_SETTINGS_SECTION_TITLE)
                                    .semantics { heading() },
                            )
                        }
                        Spacer(Modifier.height(ZumrosDimens.SpaceL - ZumrosDimens.SpaceXs))
                        rows(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }

    // Back from the sources returns to the row that opened them; otherwise the menu comes first.
    LaunchedEffect(Unit) {
        requestSafely(if (state.settings.returnedFromSources) firstRow else navFocus.getValue(section))
    }
}

@Composable
private fun ScreenTitle(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.settings_title),
        style = ZumrosType.Display,
        color = ZumrosColors.TextPrimary,
        modifier = modifier.semantics { heading() },
    )
}

/**
 * One section in the menu. Focus is the border and the lighter fill, as everywhere; the
 * section shown keeps its name in rose gold while focus is among its rows. A touch screen has
 * no focus to show, so there the section shown is also filled.
 */
@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val touch = LocalScreenLayout.current.touch
    FocusCard(
        onClick = onClick,
        container = if (touch && selected) ZumrosColors.SurfaceRaised else ZumrosColors.Transparent,
        contentColor = if (selected) ZumrosColors.Accent else ZumrosColors.TextSecondary,
        modifier = modifier.semantics { this.selected = selected },
    ) {
        Text(
            text = label,
            style = ZumrosType.Menu,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(horizontal = ZumrosDimens.SpaceL - ZumrosDimens.SpaceXs, vertical = ZumrosDimens.SpaceS),
        )
    }
}

/** What a section shows: settings that OK changes, facts that only inform, and a name over a group of them. */
private sealed interface Entry {
    val id: String

    data class Setting(
        override val id: String,
        val label: String,
        val value: String,
        val note: String? = null,
        val onClick: () -> Unit,
    ) : Entry

    /**
     * [detail] stays whole at the row's end. An [identifier] is told apart by both its ends, so
     * one too long for its row loses its middle.
     */
    data class Fact(
        override val id: String,
        val label: String,
        val value: String,
        val detail: String? = null,
        val identifier: Boolean = false,
    ) : Entry

    data class Group(override val id: String, val label: String) : Entry
}

@Composable
private fun SectionRows(entries: List<Entry>, firstRow: FocusRequester, modifier: Modifier = Modifier) {
    val touch = LocalScreenLayout.current.touch
    val last = entries.indexOfLast { it !is Entry.Group }
    val first = entries.indexOfFirst { it !is Entry.Group }
    val slots = rememberRowSlots(
        row = ZumrosDimens.SettingsRowHeight,
        gap = ZumrosDimens.SpaceM,
        edge = ZumrosDimens.ListEdge,
        rowsAbove = ROWS_ABOVE_FOCUS,
    )
    Box(modifier) {
        SlottedRows(slots) { wholeRows ->
            Column(
                modifier = Modifier
                    .testTag(TAG_SETTINGS_ROWS)
                    .fillMaxWidth()
                    .then(wholeRows)
                    .verticalScroll(rememberScrollState())
                    // Room for the focused row's border and slight growth at the top and bottom.
                    .padding(vertical = ZumrosDimens.ListEdge),
                verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
            ) {
                SectionEntries(entries, first, last, firstRow, touch)
            }
        }
    }
}

/** The rows themselves. Up and Down stay among them: beyond the first and the last there is nothing to go to. */
@Composable
private fun SectionEntries(entries: List<Entry>, first: Int, last: Int, firstRow: FocusRequester, touch: Boolean) {
    entries.forEachIndexed { index, entry ->
        val place = Modifier
            .then(if (index == first) Modifier.focusRequester(firstRow) else Modifier)
            .focusProperties {
                right = FocusRequester.Cancel
                if (index == first) up = FocusRequester.Cancel
                if (index == last) down = FocusRequester.Cancel
            }
            .testTag(settingsRowTag(entry.id))
        key(entry.id) {
            when (entry) {
                is Entry.Setting -> Column(verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
                    ActionRow(
                        text = entry.label,
                        value = entry.value,
                        onClick = entry.onClick,
                        minHeight = ZumrosDimens.SettingsRowHeight,
                        modifier = place,
                    )
                    if (entry.note != null) {
                        Text(
                            text = entry.note,
                            style = ZumrosType.Caption,
                            color = ZumrosColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = ZumrosDimens.SpaceL),
                        )
                    }
                }

                // The remote can only scroll by moving focus, so a fact takes focus too; a finger scrolls without it.
                is Entry.Fact -> FactCard(entry, focusable = !touch, modifier = place)

                // As tall as a row, so the rows after it stay on the list's grid.
                is Entry.Group -> Box(
                    modifier = Modifier.height(ZumrosDimens.SettingsRowHeight),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Text(
                        text = entry.label,
                        style = ZumrosType.Label,
                        color = ZumrosColors.TextSecondary,
                        modifier = Modifier
                            .padding(start = ZumrosDimens.SpaceL, bottom = ZumrosDimens.SpaceXs)
                            .semantics { heading() },
                    )
                }
            }
        }
    }
}

/**
 * A fact in the shape of a setting's row, without the mark that OK would change it. With the
 * remote it is one line whatever it says, so every row of a list is as tall as the next and the
 * list can show whole rows only. A touch screen scrolls freely: there a long value takes the
 * lines it needs, and a fact with a detail puts its value on a line of its own.
 */
@Composable
private fun FactCard(fact: Entry.Fact, focusable: Boolean, modifier: Modifier = Modifier) {
    val touch = LocalScreenLayout.current.touch
    FocusCard(
        onClick = {},
        focusable = focusable,
        container = ZumrosColors.SurfaceRaised,
        modifier = modifier.fillMaxWidth(),
    ) {
        val frame = Modifier
            .fillMaxWidth()
            .heightIn(min = ZumrosDimens.SettingsRowHeight)
            .padding(horizontal = ZumrosDimens.SpaceL, vertical = ZumrosDimens.SpaceS)
        if (touch && fact.detail != null) {
            Column(frame, verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceXs, Alignment.CenterVertically)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = fact.label, style = ZumrosType.Label, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(text = fact.detail, style = ZumrosType.Label, color = ZumrosColors.TextSecondary, maxLines = 1)
                }
                Text(
                    text = fact.value,
                    style = ZumrosType.Label,
                    color = ZumrosColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Row(frame, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = fact.label,
                    style = ZumrosType.Label,
                    maxLines = if (touch) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = ZumrosDimens.FactLabelWidth),
                )
                Text(
                    text = fact.value,
                    style = ZumrosType.Label,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.End,
                    maxLines = if (touch) 3 else 1,
                    overflow = if (fact.identifier && !touch) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = ZumrosDimens.SpaceM),
                )
                if (fact.detail != null) {
                    // The dot only parts the two for the eye.
                    Text(
                        text = stringResource(R.string.value_separator),
                        style = ZumrosType.Label,
                        color = ZumrosColors.TextSecondary,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                    Text(text = fact.detail, style = ZumrosType.Label, color = ZumrosColors.TextSecondary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun sectionEntries(state: TvUiState, actions: TvActions): List<Entry> = when (state.settings.section) {
    SettingsSection.DISPLAY -> listOf(
        Entry.Setting(
            id = ROW_ASPECT,
            label = stringResource(R.string.settings_aspect),
            value = stringResource(aspectLabel(state.viewer.aspectMode)),
            note = stringResource(aspectNote(state.viewer.aspectMode)),
            onClick = actions::onCycleAspectMode,
        ),
        Entry.Setting(
            id = ROW_BANNER_TIME,
            label = stringResource(R.string.settings_banner_time),
            value = stringResource(R.string.settings_seconds, state.viewer.bannerSeconds),
            note = stringResource(R.string.settings_banner_time_note),
            onClick = actions::onCycleBannerSeconds,
        ),
        Entry.Setting(
            id = ROW_CLOCK,
            label = stringResource(R.string.settings_clock),
            value = stringResource(if (state.viewer.clockAlways) R.string.settings_clock_always else R.string.settings_clock_with_banner),
            note = stringResource(if (state.viewer.clockAlways) R.string.settings_clock_always_note else R.string.settings_clock_with_banner_note),
            onClick = actions::onToggleClockAlways,
        ),
    )

    SettingsSection.PLAYBACK -> listOf(
        Entry.Setting(
            id = ROW_BUFFER,
            label = stringResource(R.string.settings_buffer),
            value = stringResource(bufferLabel(state.viewer.bufferProfile)),
            note = stringResource(bufferNote(state.viewer.bufferProfile)) + " " + stringResource(R.string.settings_buffer_restart_note),
            onClick = actions::onCycleBufferProfile,
        ),
    )

    SettingsSection.APP -> appEntries(state, actions)
    SettingsSection.DEVICE -> deviceEntries(state.settings.device)
    SettingsSection.DIAGNOSTICS -> diagnosticsEntries(state)
}

@Composable
private fun appEntries(state: TvUiState, actions: TvActions): List<Entry> = buildList {
    add(
        Entry.Setting(
            id = ROW_SOURCES,
            label = stringResource(R.string.settings_sources),
            value = state.account?.displayName.orEmpty(),
            onClick = actions::onOpenSources,
        ),
    )
    if (state.canRefresh) {
        val updated = state.settings.playlistUpdatedAtMs
        add(
            Entry.Setting(
                id = ROW_REFRESH,
                label = stringResource(R.string.settings_refresh),
                value = if (state.refreshing) stringResource(R.string.settings_refreshing) else "",
                note = when {
                    state.notice?.refreshFailed == true -> stringResource(R.string.playlist_notice_refresh_failed)
                    updated != null -> stringResource(R.string.settings_refresh_note, updatedText(updated))
                    else -> null
                },
                onClick = actions::onRefreshPlaylist,
            ),
        )
    }
    add(
        Entry.Fact(
            id = ROW_VERSION,
            label = stringResource(R.string.settings_version),
            value = state.settings.device?.appVersion ?: stringResource(R.string.value_none),
        ),
    )
}

@Composable
private fun deviceEntries(device: DeviceFacts?): List<Entry> {
    if (device == null) {
        return listOf(Entry.Fact(id = ROW_DEVICE_LOADING, label = stringResource(R.string.settings_device_loading), value = ""))
    }
    val none = stringResource(R.string.value_none)
    val ram = device.totalRamMb?.let(::memorySize)
    return buildList {
        add(Entry.Fact("model", stringResource(R.string.settings_device_model), device.model))
        add(Entry.Fact("android", stringResource(R.string.settings_device_android), stringResource(R.string.settings_android_value, device.android, device.apiLevel)))
        add(
            Entry.Fact(
                id = "ram",
                label = stringResource(R.string.settings_device_ram),
                value = when {
                    ram == null -> none
                    ram.gigabytes != null -> stringResource(R.string.settings_gigabytes, ram.gigabytes, ram.megabytes)
                    else -> stringResource(R.string.settings_megabytes, ram.megabytes)
                },
            ),
        )
        add(Entry.Fact("memory-class", stringResource(R.string.settings_device_memory_class), stringResource(R.string.settings_megabytes, device.memoryClassMb.toLong())))
        add(Entry.Fact("low-ram", stringResource(R.string.settings_device_low_ram), stringResource(if (device.lowRam) R.string.info_yes else R.string.info_no)))
        add(
            Entry.Fact(
                id = "display",
                label = stringResource(R.string.settings_device_display),
                value = device.display?.let { stringResource(R.string.settings_display_value, it.width, it.height, refreshRateText(it.refreshRate)) } ?: none,
            ),
        )
        add(Entry.Fact("density", stringResource(R.string.settings_device_density), stringResource(R.string.settings_dpi, device.densityDpi)))
        if (device.videoDecoders.isEmpty()) {
            add(Entry.Group("decoders", stringResource(R.string.settings_decoders)))
            add(Entry.Fact("decoder-none", stringResource(R.string.settings_decoders_none), ""))
        }
        // Which of the two a decoder is, its heading says. A device that cannot tell has one list.
        listOf(
            Triple("decoders-hardware", R.string.settings_decoders_hardware, true),
            Triple("decoders-software", R.string.settings_decoders_software, false),
            Triple("decoders", R.string.settings_decoders, null),
        ).forEach { (id, title, hardware) ->
            val decoders = device.videoDecoders.filter { it.hardware == hardware }
            if (decoders.isNotEmpty()) add(Entry.Group(id, stringResource(title)))
            decoders.forEach { decoder ->
                add(
                    Entry.Fact(
                        id = "decoder:${decoder.name}:${decoder.codec}",
                        label = codecLabel(decoder.codec),
                        value = decoder.name,
                        // The largest picture it takes.
                        detail = if (decoder.maxWidth != null && decoder.maxHeight != null) {
                            stringResource(R.string.settings_decoder_size, decoder.maxWidth, decoder.maxHeight)
                        } else {
                            null
                        },
                        identifier = true,
                    ),
                )
            }
        }
    }
}

@Composable
private fun diagnosticsEntries(state: TvUiState): List<Entry> {
    val none = stringResource(R.string.value_none)
    val source = when {
        state.testMode -> stringResource(R.string.settings_source_test)
        else -> state.sources.firstOrNull { it.id == state.activeSourceId }?.name ?: none
    }
    val playback = state.playback
    val status = stringResource(
        when {
            playback.recovering -> R.string.settings_playback_recovering
            playback.status is PlaybackStatus.Failed -> R.string.settings_playback_failed
            playback.status == PlaybackStatus.Playing -> R.string.settings_playback_playing
            playback.status == PlaybackStatus.Buffering -> R.string.settings_playback_buffering
            playback.status == PlaybackStatus.Preparing -> R.string.settings_playback_preparing
            else -> R.string.settings_playback_idle
        },
    )
    return buildList {
        add(Entry.Fact("connection", stringResource(R.string.settings_diag_connection), stringResource(if (state.online) R.string.settings_online else R.string.settings_offline)))
        add(Entry.Fact("server", stringResource(R.string.settings_diag_server), state.settings.serverHost ?: none))
        add(Entry.Fact("source", stringResource(R.string.settings_diag_source), source))
        add(Entry.Fact("channels", stringResource(R.string.settings_diag_channels), state.channels.size.toString()))
        add(
            Entry.Fact(
                id = "updated",
                label = stringResource(R.string.settings_diag_updated),
                value = state.settings.playlistUpdatedAtMs?.let { updatedText(it) } ?: none,
            ),
        )
        add(Entry.Fact("playback", stringResource(R.string.settings_diag_playback), status))
        if (state.playingKey != null) {
            add(
                Entry.Fact(
                    id = "address",
                    label = stringResource(R.string.settings_diag_address),
                    value = stringResource(R.string.settings_address_value, playback.address, playback.addresses),
                ),
            )
        }
    }
}

@StringRes
private fun sectionTitle(section: SettingsSection): Int = when (section) {
    SettingsSection.DISPLAY -> R.string.settings_section_display
    SettingsSection.PLAYBACK -> R.string.settings_section_playback
    SettingsSection.APP -> R.string.settings_section_app
    SettingsSection.DEVICE -> R.string.settings_section_device
    SettingsSection.DIAGNOSTICS -> R.string.settings_section_diagnostics
}

@StringRes
private fun aspectLabel(mode: AspectMode): Int = when (mode) {
    AspectMode.FIT -> R.string.settings_aspect_fit
    AspectMode.FILL -> R.string.settings_aspect_fill
    AspectMode.STRETCH -> R.string.settings_aspect_stretch
}

@StringRes
private fun aspectNote(mode: AspectMode): Int = when (mode) {
    AspectMode.FIT -> R.string.settings_aspect_fit_note
    AspectMode.FILL -> R.string.settings_aspect_fill_note
    AspectMode.STRETCH -> R.string.settings_aspect_stretch_note
}

@StringRes
private fun bufferLabel(profile: BufferProfile): Int = when (profile) {
    BufferProfile.LOW_LATENCY -> R.string.settings_buffer_low_latency
    BufferProfile.BALANCED -> R.string.settings_buffer_balanced
    BufferProfile.STABLE -> R.string.settings_buffer_stable
}

@StringRes
private fun bufferNote(profile: BufferProfile): Int = when (profile) {
    BufferProfile.LOW_LATENCY -> R.string.settings_buffer_low_latency_note
    BufferProfile.BALANCED -> R.string.settings_buffer_balanced_note
    BufferProfile.STABLE -> R.string.settings_buffer_stable_note
}

const val ROW_ASPECT = "aspect"
const val ROW_BANNER_TIME = "banner-time"
const val ROW_CLOCK = "clock"
const val ROW_BUFFER = "buffer"
const val ROW_SOURCES = "sources"
const val ROW_REFRESH = "refresh"
const val ROW_VERSION = "version"
const val ROW_DEVICE_LOADING = "device-loading"

/** Rows kept above the focused one while a section scrolls. */
private const val ROWS_ABOVE_FOCUS = 2

const val TAG_SETTINGS_SCREEN = "settings-screen"
const val TAG_SETTINGS_SECTION_TITLE = "settings-section-title"
const val TAG_SETTINGS_ROWS = "settings-rows"

fun settingsSectionTag(section: SettingsSection) = "settings-section:${section.name.lowercase()}"

fun settingsRowTag(id: String) = "settings-row:$id"
