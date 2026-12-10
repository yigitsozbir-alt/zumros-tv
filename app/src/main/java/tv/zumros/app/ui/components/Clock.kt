package tv.zumros.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import java.time.ZoneId

/**
 * The time and date in the top corner while the banner or the channel list is on screen. It
 * reads the device's clock and wakes only when the minute turns, and only while it is shown.
 * A soft shadow keeps it legible over a bright picture without a panel behind it.
 */
@Composable
fun Clock(modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // A message on the view's own queue, not a coroutine: it follows the real clock, also in
    // UI tests, and goes away with the view.
    val view = LocalView.current
    DisposableEffect(view) {
        val tick = object : Runnable {
            override fun run() {
                now = System.currentTimeMillis()
                view.postDelayed(this, msUntilNextMinute(now))
            }
        }
        view.postDelayed(tick, msUntilNextMinute(now))
        onDispose { view.removeCallbacks(tick) }
    }
    val text = remember(now / CLOCK_MINUTE_MS) { clockText(now, ZoneId.systemDefault()) }
    val shadow = Shadow(color = ZumrosColors.Scrim, blurRadius = ZumrosDimens.CLOCK_SHADOW_BLUR_PX)
    Column(modifier = modifier.testTag(TAG_CLOCK), horizontalAlignment = Alignment.End) {
        Text(
            text = text.time,
            style = MaterialTheme.typography.headlineMedium.copy(shadow = shadow),
            color = ZumrosColors.TextPrimary,
        )
        Text(
            text = text.date,
            style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
            color = ZumrosColors.TextPrimary,
        )
    }
}

const val TAG_CLOCK = "clock"
