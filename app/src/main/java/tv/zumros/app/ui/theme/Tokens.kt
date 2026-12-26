package tv.zumros.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The colours one identity gives the app's surfaces. The app has two, and a screen shows one of
 * them: [RosePalette], the owner's brand, everywhere; [WatchPalette] on Watch Party's pages and
 * on the player of a device that is in a room (`docs/design.md`, Watch Party).
 */
@Immutable
class ZumrosPalette(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceFocused: Color,
    val card: Color,
    val tile: Color,
    val panel: Color,
    val dialog: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val outline: Color,
)

/**
 * The owner's brand (rose gold and blush on dark plum) after the owner's design reference of
 * 2026-12-11 (docs/brand.md). Tune it on the TV itself, which shifts colours and crushes
 * near-black tones.
 *
 * Contrast on the background: primary text 18.8:1, secondary 10.0:1, accent 10.1:1, its soft
 * tone 13.0:1, error 6.8:1; text on the accent 10.1:1. On a focused surface, the lightest,
 * secondary text keeps 7.3:1.
 */
val RosePalette = ZumrosPalette(
    background = Color(0xFF170F19),
    surface = Color(0xFF211825),
    surfaceRaised = Color(0xFF2E2233),
    surfaceFocused = Color(0xFF39273B),
    card = Color(0xFF251A28),
    tile = Color(0xFF402E43),
    panel = Color(0xF5170F19),
    dialog = Color(0xFF1D1320),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFC8B9C2),
    accent = Color(0xFFE9B1A8),
    accentSoft = Color(0xFFF6CDD0),
    onAccent = Color(0xFF170F19),
    outline = Color(0x73E9B1A8),
)

/** Watch Party's own colours, amber and champagne on anthracite; the web pages have the same. */
val WatchPalette = ZumrosPalette(
    background = Color(0xFF101012),
    surface = Color(0xFF19191C),
    surfaceRaised = Color(0xFF29292D),
    surfaceFocused = Color(0xFF38322A),
    card = Color(0xFF1F1F22),
    tile = Color(0xFF3B362E),
    panel = Color(0xF5101012),
    dialog = Color(0xFF161618),
    textPrimary = Color(0xFFF7F4EE),
    textSecondary = Color(0xFFBDB6AA),
    accent = Color(0xFFE9B765),
    accentSoft = Color(0xFFF3DDB3),
    onAccent = Color(0xFF17120A),
    outline = Color(0x73E9B765),
)

internal val LocalPalette = staticCompositionLocalOf { RosePalette }

/** Design tokens from CLAUDE.md, in the colours of the identity on screen. Screens use these only. */
object ZumrosColors {
    val Background: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.background

    /** Opaque panels on the background: the sign-in card, a settings pane. */
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surface

    /** Controls at rest: buttons, keys, fields, the rows of a dialog or of the settings. */
    val SurfaceRaised: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surfaceRaised

    /** A focused row or control, under its accent border. */
    val SurfaceFocused: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surfaceFocused

    /** A channel or category row at rest inside a floating panel. */
    val Card: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.card

    /** The tile behind a channel's letter, later its logo. */
    val Tile: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.tile

    /**
     * [Background] at 96 % for the panels that float over live video: the channel panel, search
     * and the banner. Over a white frame plum is still #201822, where [TextSecondary] keeps 9:1.
     */
    val Panel: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.panel

    /** Dialogs and the error panel, drawn over dimmed video. */
    val Dialog: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.dialog

    val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textPrimary
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textSecondary

    /** Rose gold, or amber: focus, the playing channel, the chosen category, the primary action. */
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent

    /** Blush, or champagne: the logo's second tone, a tile's letter, the pairing code. Never a second focus colour. */
    val AccentSoft: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accentSoft
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.onAccent

    /** [Accent] at 45 %: the thin outline of a button at rest. */
    val Outline: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.outline

    // The same in both identities.

    /** Black at 60 % over the video behind a dialog or an error. */
    val Dim = Color(0x99000000)
    val Error = Color(0xFFFF6B6B)

    /** [Error] faintly behind an error message, so it reads as a panel, not as loose text. */
    val ErrorContainer = Color(0x26FF6B6B)
    val Transparent = Color.Transparent

    /** The soft light around the splash's line, which only the app's own brand has. */
    val SplashGlow = Color(0x40E9B1A8)
}

object ZumrosDimens {
    val SafeHorizontal = 48.dp
    val SafeVertical = 27.dp

    /** A phone has no overscan: its margins only keep content off the rounded edges. */
    val TouchMarginHorizontal = 16.dp
    val TouchMarginVertical = 12.dp

    /** Narrower than this, a touch screen is a phone held upright: video on top, the list below. */
    const val COMPACT_MAX_WIDTH_DP = 600

    /** The video's place on an upright phone; the picture keeps its own ratio inside it. */
    const val COMPACT_VIDEO_ASPECT = 16f / 9f

    /** How far a finger travels up or down the video to change channel. Tune on a phone. */
    val ChannelSwipeDistance = 48.dp

    val SpaceXs = 4.dp
    val SpaceS = 8.dp
    val SpaceSm = 12.dp
    val SpaceM = 16.dp
    val SpaceL = 24.dp
    val SpaceXl = 32.dp

    val BorderThin = 1.dp
    val FocusBorder = 2.dp
    val CornerPanel = 16.dp
    val CornerCard = 10.dp
    val CornerTile = 8.dp

    val ProgressSize = 40.dp
    val ProgressSizeSmall = 20.dp
    val ProgressSizeTiny = 12.dp
    val ProgressStroke = 4.dp
    val ProgressStrokeSmall = 2.dp

    /*
     * Floating panels over the video. A panel's edge may sit outside the safe margin; its
     * padding brings what it holds back onto it (36 + 12 = 48 dp).
     */
    val FloatingInsetHorizontal = 36.dp
    val FloatingInsetVertical = 32.dp
    val PanelPadding = 12.dp

    /** The channel panel: a third of the 960 dp canvas, the rest stays video. */
    val ChannelPanelWidth = 322.dp

    /** Five rows of this height, 8 dp apart, fill the panel under its header, as the reference draws them. */
    val ChannelRowHeight = 64.dp
    val ChannelRowGap = 8.dp
    val ChannelNumberWidth = 40.dp

    /** A list's own padding above its first row and below its last: room for the focus border. */
    val ListEdge = 4.dp

    /** The channel's tile (its first letter, later its logo) in a row and in the banner. */
    val ChannelTileSize = 38.dp
    val BannerTileSize = 44.dp
    val PlayingMarkerWidth = 3.dp
    val PlayingMarkerHeight = 32.dp
    /** Eight categories fit the panel at this height. */
    val CategoryRowHeight = 44.dp

    /** A square action in a panel's header, and the drawing inside it. */
    val IconButtonSize = 36.dp
    val IconSize = 18.dp
    val IconSizeSmall = 14.dp

    val BannerHeight = 96.dp

    /** The least room the banner keeps for a name, so that its second column starts where the reference has it. */
    val BannerNameMinWidth = 190.dp

    /** The shade behind the logo and the clock, from the top edge down to nothing. */
    val TopShadeHeight = 120.dp

    val DialogWidth = 440.dp
    val DialogPadding = 24.dp
    val ActionRowHeight = 44.dp
    val ActionRowGap = 6.dp

    /** The 540 dp canvas less both safe margins: a channel's eight actions fit without scrolling. */
    val DialogMaxHeight = 486.dp

    /** The name's column in a list of facts (channel information, the device, diagnostics). */
    val FactLabelWidth = 170.dp

    /** One key of the on-screen keyboard and of the number pad. */
    val KeySize = 36.dp
    val KeyGap = 8.dp
    val SearchResultHeight = 44.dp

    /** A field that is typed into, on the remote's key pad or with a keyboard. */
    val FieldHeight = 48.dp

    /** A result's category, in a column of its own so the names line up. */
    val SearchGroupWidth = 110.dp

    /*
     * The settings screen, as the owner's reference draws it: its title and menu stand further
     * in than the safe margin, and the chosen section's rows fill a column beside the menu.
     */
    val SettingsInsetHorizontal = 68.dp
    val SettingsInsetTop = 64.dp
    val SettingsNavWidth = 230.dp
    val SettingsNavItemHeight = 40.dp
    val SettingsPaneGap = 64.dp
    val SettingsPaneWidth = 486.dp
    val SettingsRowHeight = 48.dp

    /** The two actions of the error panel, as wide as each other. */
    val ButtonMinWidth = 190.dp
    val ButtonMinHeight = 50.dp

    /** The one action of a screen that waits for it, the update's GÜNCELLE: easy to find and press from across a room. */
    val ButtonLargeMinWidth = 320.dp
    val ButtonLargeMinHeight = 64.dp

    /** A bar that shows how much of a task is done, and how wide the update screen draws it. */
    val ProgressBarHeight = 8.dp
    val UpdateProgressWidth = 440.dp
    val ErrorPanelWidth = 610.dp
    val ErrorPanelPaddingVertical = 44.dp

    val FormContentWidth = 600.dp

    /** The sign-in card beside the brand on a wide screen. */
    val SignInCardWidth = 460.dp

    /** From this width the sign-in screen puts the brand and the form side by side. */
    const val SIGN_IN_TWO_PANE_MIN_WIDTH_DP = 720

    val CheckboxSize = 20.dp
    val CheckmarkStroke = 2.5.dp
    val ErrorMarkWidth = 4.dp

    /** The symbol's height in each brand mark size; its width follows the drawing. */
    val BrandSymbolSmall = 22.dp
    val BrandSymbolMedium = 36.dp
    val BrandSymbolLarge = 96.dp

    /** The line of light under the splash's wordmark, which grows from its middle as the app starts. */
    val SplashLineWidth = 230.dp
    val SplashLineHeight = 2.dp
    val SplashGlowHeight = 16.dp

    /**
     * The logo's band at the top of a brand page (pairing, no connection) and the small print's
     * at its bottom: equal, so what stands between them is centred on the screen.
     */
    val BrandPageEdgeHeight = 54.dp

    /** The pairing code's frame. */
    val PairingCodeWidth = 440.dp
    val PairingCodeHeight = 76.dp

    /** The clock's height in the top corner: what shows there under it starts below this. */
    val ClockClearance = 72.dp

    /** The clock's shadow over a bright picture, in pixels as Compose's text shadow takes it. */
    const val CLOCK_SHADOW_BLUR_PX = 12f

    val MetricsPanelWidth = 380.dp

    /*
     * Watch Party. Its home covers a column at the left and leaves the picture visible beside
     * it; a room is a floating panel at the right, as the channels are one at the left.
     */
    val WatchColumnWidth = 512.dp
    val WatchCardWidth = 300.dp
    val WatchCardHeight = 156.dp
    val WatchTicketWidth = 200.dp
    val WatchTicketHeight = 72.dp
    val WatchPersonWidth = 72.dp
    val WatchPersonHeight = 98.dp
    val WatchPersonTile = 44.dp
    val WatchDialogWidth = 500.dp
    val WatchMarkSmall = 14.dp
    val WatchMarkMedium = 18.dp

    val RoomPanelWidth = 336.dp
    val RoomHeaderHeight = 52.dp
    val SeatSize = 32.dp
    val SeatSizeSmall = 28.dp
    val ReactionKeyHeight = 38.dp
    val ReactionKeyGap = 4.dp

    /** Eight rows of keys, the message and the panel's header fit its height. */
    val MessageKeyHeight = 32.dp

    /** What is said over the picture stands above the banner's place, at the right. */
    val WatchNoticeWidth = 344.dp
    val WatchNoticeBottom = 140.dp
    val ReactionRise = 120.dp
    val ReactionColumn = 76.dp

    /** The count on the seat icon. */
    val BadgeSize = 16.dp
}

/** The wordmark's look: Manrope SemiBold, slightly tightened, as in the owner's logo. */
object ZumrosBrandType {
    const val WORDMARK_LETTER_SPACING_EM = -0.02f

    /** Spaced characters are easier to read out from across a room and to type in the panel. */
    const val PAIRING_CODE_LETTER_SPACING_EM = 0.06f
}

object ZumrosShapes {
    /** Floating panels, dialogs and the banner. */
    val Panel = RoundedCornerShape(ZumrosDimens.CornerPanel)

    /** Rows, buttons, keys and fields. */
    val Card = RoundedCornerShape(ZumrosDimens.CornerCard)
    val Tile = RoundedCornerShape(ZumrosDimens.CornerTile)
    val Marker = RoundedCornerShape(percent = 50)
}

object ZumrosMotion {
    /** tv-material's focus scale, kept slight: the border and the lighter fill carry the focus signal. */
    const val FOCUSED_SCALE = 1.02f
    const val PROGRESS_ROTATION_MS = 900

    /** Untuned: delays the rebuffering indicator so brief stalls don't flicker. To be measured on the device. */
    const val BUFFERING_INDICATOR_DELAY_MS = 500L

    /**
     * A floating panel or dialog arrives with a short fade and slide and leaves at once, so a
     * press is never kept waiting. The owner's reference asks for 200–240 ms.
     */
    const val PANEL_ENTER_MS = 220
    val PanelEnterOffset = 16.dp

    /** The banner and the top bar fade in a little faster; they come with every channel change. */
    const val BANNER_ENTER_MS = 180
    val BannerEnterOffset = 8.dp

    /** Material's emphasized-decelerate curve: quick to arrive, soft to settle. */
    val EnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /*
     * The brand intro plays once per launch, about a second in all, while the app restores the
     * session and starts the last channel underneath; it never loops and never waits for the
     * network.
     */
    const val SPLASH_MARK_IN_MS = 550
    const val SPLASH_MARK_START_SCALE = 0.94f
    const val SPLASH_LINE_DELAY_MS = 150
    const val SPLASH_LINE_MS = 700
    const val SPLASH_FADE_OUT_MS = 250

    /** A reaction rises once over the picture and is gone; read in the draw phase only. */
    const val REACTION_MS = 1_600
}
