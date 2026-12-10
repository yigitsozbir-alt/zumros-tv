package tv.zumros.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Design tokens from CLAUDE.md, in the owner's brand (direction B, 2026-12-10: rose gold and
 * blush on dark plum, docs/brand.md). Tune them on the TV itself, which shifts colours and
 * crushes near-black tones. Screens use these tokens only.
 *
 * Contrast on [Background]: [TextPrimary] 18.8:1, [TextSecondary] 10.0:1, [Accent] 10.1:1,
 * [AccentSoft] 13.0:1, [Error] 6.8:1; [OnAccent] on [Accent] 10.1:1.
 */
object ZumrosColors {
    val Background = Color(0xFF170F19)
    val Surface = Color(0xFF211825)
    val SurfaceRaised = Color(0xFF2E2233)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFC8B9C2)

    /** Rose gold: focus, the playing channel, the primary action, the logo's body. */
    val Accent = Color(0xFFE9B1A8)

    /** Blush: the logo's second tone only. Never a second focus colour. */
    val AccentSoft = Color(0xFFF6CDD0)
    val OnAccent = Color(0xFF170F19)
    val Error = Color(0xFFFF6B6B)

    /**
     * [Background] at 85 % for panels drawn over video, the channel sidebar included. Over a
     * white frame it is still #3A333C, where [TextSecondary] keeps 6.5:1.
     */
    val Scrim = Color(0xD9170F19)
    val Transparent = Color.Transparent

    /** The brand background's soft light, drawn once behind the splash, sign-in and connection screens. */
    val BrandGlow = Color(0x26E9B1A8)

    /** The brand background's two still lines, after the owner's reference screens. */
    val BrandWave = Color(0x33E9B1A8)

    /** The soft light around the splash's line. */
    val SplashGlow = Color(0x40E9B1A8)

    /** [Error] faintly behind an error message, so it reads as a panel, not as loose text. */
    val ErrorContainer = Color(0x26FF6B6B)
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
    val SpaceM = 16.dp
    val SpaceL = 24.dp
    val SpaceXl = 32.dp

    val BorderThin = 1.dp
    val FocusBorder = 2.dp
    val CornerRadius = 8.dp

    val ProgressSize = 40.dp
    val ProgressSizeSmall = 20.dp
    val ProgressStroke = 4.dp
    val ProgressStrokeSmall = 2.dp

    /** Share of the screen's width the channel sidebar covers; the rest stays video. Tune on the TV. */
    const val SIDEBAR_WIDTH_FRACTION = 0.33f

    /** Share of the width beside the sidebar that the category panel takes while it is open. */
    const val CATEGORY_PANEL_WIDTH_FRACTION = 0.5f

    /** Share of the width beside the sidebar that the channel editor takes while it is open. */
    const val EDITOR_WIDTH_FRACTION = 0.7f

    /** The 540 dp canvas less both vertical safe margins. */
    val EditorPanelMaxHeight = 486.dp

    val ChannelNumberWidth = 44.dp

    /** The channel's tile (its first letter, later its logo) in a list row and in the banner. */
    val ChannelTileSize = 40.dp
    val BannerTileSize = 56.dp
    val BannerDividerHeight = 44.dp
    val WarningIconSize = 48.dp
    val PlayingMarkerWidth = 4.dp
    val PlayingMarkerHeight = 28.dp

    val FormContentWidth = 600.dp

    /** The sign-in card beside the brand on a wide screen. */
    val SignInCardWidth = 460.dp

    /** From this width the sign-in screen puts the brand and the form side by side. */
    const val SIGN_IN_TWO_PANE_MIN_WIDTH_DP = 720

    val CheckboxSize = 20.dp
    val CheckmarkStroke = 2.5.dp
    val ErrorMarkWidth = 4.dp

    /** The symbol's height in each brand mark size; its width follows the drawing (5:4). */
    val BrandSymbolSmall = 28.dp
    val BrandSymbolMedium = 40.dp
    val BrandSymbolLarge = 96.dp

    /** The line of light under the splash's wordmark, which grows from its middle as the app starts. */
    val SplashLineWidth = 360.dp
    val SplashLineHeight = 2.dp
    val SplashGlowHeight = 16.dp

    /** The pairing code's frame. */
    val PairingCodePaddingHorizontal = 40.dp
    val PairingCodePaddingVertical = 12.dp

    /** The no-network mark on the connection screen. */
    val ConnectionIconSize = 64.dp

    /** The clock's height in the top corner: what shows there under it starts below this. */
    val ClockClearance = 72.dp

    /** The clock's shadow over a bright picture, in pixels as Compose's text shadow takes it. */
    const val CLOCK_SHADOW_BLUR_PX = 12f

    /** Wide enough for the error panel's three buttons side by side on the 960 dp canvas. */
    val ErrorPanelWidth = 680.dp
    val MetricsPanelWidth = 380.dp
}

/** The wordmark's look: Manrope SemiBold, slightly tightened, as in the owner's logo. */
object ZumrosBrandType {
    const val WORDMARK_LETTER_SPACING_EM = -0.02f

    /** Spaced characters are easier to read out from across a room and to type in the panel. */
    const val PAIRING_CODE_LETTER_SPACING_EM = 0.2f
}

object ZumrosShapes {
    val Panel = RoundedCornerShape(ZumrosDimens.CornerRadius)
}

object ZumrosMotion {
    /** tv-material's focus scale; the rose-gold border carries most of the focus signal. */
    const val FOCUSED_SCALE = 1.03f
    const val PROGRESS_ROTATION_MS = 900

    /** Untuned: delays the rebuffering indicator so brief stalls don't flicker. To be measured on the device. */
    const val BUFFERING_INDICATOR_DELAY_MS = 500L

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
}
