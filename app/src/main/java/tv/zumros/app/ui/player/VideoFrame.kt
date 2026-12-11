package tv.zumros.app.ui.player

import tv.zumros.app.data.settings.AspectMode
import kotlin.math.roundToInt

// Plain arithmetic, no Compose: the picture's size is tested on the JVM.

data class FrameSize(val width: Int, val height: Int)

/**
 * The size of the video surface inside a [width] × [height] screen for a picture [ratio] wide
 * per unit of height.
 * - [AspectMode.FIT] keeps the whole picture in view, with bars beside or above it.
 * - [AspectMode.FILL] covers the screen and lets the picture run past it the other way.
 * - [AspectMode.STRETCH] is the screen's own size, whatever the picture's shape.
 *
 * A picture whose shape is not known yet is given the whole screen.
 */
fun videoFrame(width: Int, height: Int, ratio: Float?, mode: AspectMode): FrameSize {
    if (ratio == null || ratio <= 0f || ratio.isNaN() || width <= 0 || height <= 0 || mode == AspectMode.STRETCH) {
        return FrameSize(width, height)
    }
    val wider = ratio > width.toFloat() / height
    // FIT is bound by the side the picture reaches first, FILL by the other.
    val boundByWidth = if (mode == AspectMode.FIT) wider else !wider
    return if (boundByWidth) {
        FrameSize(width, (width / ratio).roundToInt().coerceAtLeast(1))
    } else {
        FrameSize((height * ratio).roundToInt().coerceAtLeast(1), height)
    }
}
