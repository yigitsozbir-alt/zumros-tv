package tv.zumros.app.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.brand.BrandMark
import tv.zumros.app.ui.brand.BrandMarkSize
import tv.zumros.app.ui.components.Clock
import tv.zumros.app.ui.components.enterFrom
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion
import tv.zumros.app.ui.watch.WatchMark

/**
 * The logo and the clock across the top of the picture. They come and go with the banner, so
 * nothing stays over the video unless the viewer chose to keep them. A soft shade behind them,
 * darkest at the top edge, keeps both legible over a bright picture without a box around
 * either. It never takes focus.
 */
@Composable
fun PlayerTopBar(modifier: Modifier = Modifier, inRoom: Boolean = false) {
    val layout = LocalScreenLayout.current
    Row(
        modifier = modifier
            .testTag(TAG_TOP_BAR)
            .fillMaxWidth()
            .height(ZumrosDimens.TopShadeHeight)
            .enterFrom(offsetY = -ZumrosMotion.BannerEnterOffset, durationMs = ZumrosMotion.BANNER_ENTER_MS)
            .drawWithCache {
                val shade = Brush.verticalGradient(listOf(ZumrosColors.Dim, ZumrosColors.Transparent))
                onDrawBehind { drawRect(shade) }
            }
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        if (inRoom) WatchMark() else BrandMark(size = BrandMarkSize.Small)
        Clock()
    }
}

/**
 * Whether the logo and the clock show. They come with the banner. A viewer who chose [always]
 * keeps them while the picture plays with nothing over it ([pictureClear]): a panel, a screen or
 * an error has the picture to itself. An upright phone's video box is too small for either.
 */
internal fun topBarShown(compact: Boolean, bannerShown: Boolean, always: Boolean, pictureClear: Boolean): Boolean =
    !compact && (bannerShown || (always && pictureClear))

const val TAG_TOP_BAR = "top-bar"
