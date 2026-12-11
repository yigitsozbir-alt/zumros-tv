package tv.zumros.app.ui.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Text
import tv.zumros.app.ui.LocalScreenLayout
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

/**
 * A screen that stands in the brand's own space instead of over the picture: pairing, and no
 * connection. Flat plum, the logo small at the top centre, [content] centred on the screen and,
 * when there is one, a line of small print at the bottom. Flat on purpose: a soft glow on a
 * near-black colour breaks into bands on a TV panel.
 */
@Composable
fun BrandPage(
    modifier: Modifier = Modifier,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val layout = LocalScreenLayout.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .blockTouchesBelow()
            .background(ZumrosColors.Background)
            .then(if (layout.touch) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(horizontal = layout.marginHorizontal, vertical = layout.marginVertical),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(ZumrosDimens.BrandPageEdgeHeight), contentAlignment = Alignment.BottomCenter) {
            BrandMark(size = BrandMarkSize.Small)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = ZumrosDimens.FormContentWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = ZumrosDimens.SpaceM),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
        Box(Modifier.height(ZumrosDimens.BrandPageEdgeHeight).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            if (footer != null) {
                Text(
                    text = footer,
                    style = ZumrosType.Caption,
                    color = ZumrosColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = ZumrosDimens.SpaceS),
                )
            }
        }
    }
}
