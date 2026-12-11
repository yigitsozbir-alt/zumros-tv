package tv.zumros.app.ui.player

import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import tv.zumros.app.data.settings.AspectMode

/**
 * The single video surface. It is created once and only resized when the stream's aspect
 * ratio or the viewer's [mode] changes; overlays draw above it without recreating it.
 * In [AspectMode.FILL] the surface is larger than the screen, which crops what runs past it.
 */
@Composable
fun VideoSurface(
    aspectRatio: Float?,
    onAttach: (SurfaceView) -> Unit,
    onDetach: (SurfaceView) -> Unit,
    modifier: Modifier = Modifier,
    mode: AspectMode = AspectMode.FIT,
) {
    Box(modifier.fillMaxSize().clipToBounds()) {
        AndroidView(
            factory = { context -> SurfaceView(context).also(onAttach) },
            modifier = Modifier.layout { measurable, constraints ->
                val frame = videoFrame(constraints.maxWidth, constraints.maxHeight, aspectRatio, mode)
                val placeable = measurable.measure(Constraints.fixed(frame.width, frame.height))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((constraints.maxWidth - frame.width) / 2, (constraints.maxHeight - frame.height) / 2)
                }
            },
            onRelease = onDetach,
        )
    }
}
