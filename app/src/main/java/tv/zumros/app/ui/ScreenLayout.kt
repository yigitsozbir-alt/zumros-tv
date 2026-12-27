package tv.zumros.app.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import tv.zumros.app.ui.theme.ZumrosDimens

/**
 * How the screen is used. A TV is driven with a remote and keeps the overscan-safe margins.
 * A phone is touched; held upright ([compact]) its video sits on top and the channel list
 * below it, turned sideways it is laid out like a TV.
 */
@Immutable
data class ScreenLayout(val touch: Boolean, val compact: Boolean) {
    val marginHorizontal: Dp get() = if (touch) ZumrosDimens.TouchMarginHorizontal else ZumrosDimens.SafeHorizontal
    val marginVertical: Dp get() = if (touch) ZumrosDimens.TouchMarginVertical else ZumrosDimens.SafeVertical

    companion object {
        val Tv = ScreenLayout(touch = false, compact = false)
    }
}

val LocalScreenLayout = staticCompositionLocalOf { ScreenLayout.Tv }

/** A television is never treated as touch, whatever its panel reports. */
val Configuration.isTouched: Boolean
    get() = uiMode and Configuration.UI_MODE_TYPE_MASK != Configuration.UI_MODE_TYPE_TELEVISION &&
        touchscreen != Configuration.TOUCHSCREEN_NOTOUCH

@Composable
fun rememberScreenLayout(): ScreenLayout {
    val configuration = LocalConfiguration.current
    val touch = configuration.isTouched
    val compact = touch && configuration.screenWidthDp < ZumrosDimens.COMPACT_MAX_WIDTH_DP
    return remember(touch, compact) { ScreenLayout(touch, compact) }
}
