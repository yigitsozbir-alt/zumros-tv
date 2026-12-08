package tv.zumros.app.ui.player

import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The single video surface. It is created once and only resized when the stream's
 * aspect ratio changes; overlays draw above it without recreating it.
 */
@Composable
fun VideoSurface(
    aspectRatio: Float?,
    onAttach: (SurfaceView) -> Unit,
    onDetach: (SurfaceView) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context -> SurfaceView(context).also(onAttach) },
            modifier = if (aspectRatio != null && aspectRatio > 0f) Modifier.aspectRatio(aspectRatio) else Modifier.fillMaxSize(),
            onRelease = onDetach,
        )
    }
}
