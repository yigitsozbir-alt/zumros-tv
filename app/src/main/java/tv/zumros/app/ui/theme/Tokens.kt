package tv.zumros.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Design tokens from CLAUDE.md. Initial values, to be tuned on the TV itself. */
object ZumrosColors {
    val Background = Color(0xFF0E131A)
    val Surface = Color(0xFF161D27)
    val SurfaceRaised = Color(0xFF1E2733)
    val TextPrimary = Color(0xFFE6EAF0)
    val TextSecondary = Color(0xFF9AA5B4)
    val Accent = Color(0xFF2EC4B6)
    val OnAccent = Color(0xFF0E131A)
    val Error = Color(0xFFFF6B6B)

    /**
     * [Background] at 85 % for panels drawn over video, the channel sidebar included. Over a
     * white frame it is still #32363C, where [TextSecondary] keeps 4.8:1.
     */
    val Scrim = Color(0xD90E131A)
    val Transparent = Color.Transparent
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
    val PlayingMarkerWidth = 4.dp
    val PlayingMarkerHeight = 28.dp

    val FormContentWidth = 600.dp
    val ErrorPanelWidth = 560.dp
    val MetricsPanelWidth = 380.dp
}

object ZumrosShapes {
    val Panel = RoundedCornerShape(ZumrosDimens.CornerRadius)
}

object ZumrosMotion {
    /** tv-material's focus scale; the turquoise border carries most of the focus signal. */
    const val FOCUSED_SCALE = 1.03f
    const val PROGRESS_ROTATION_MS = 900

    /** Untuned: delays the rebuffering indicator so brief stalls don't flicker. To be measured on the device. */
    const val BUFFERING_INDICATOR_DELAY_MS = 500L
}
