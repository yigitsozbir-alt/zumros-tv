package tv.zumros.app.ui.brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.theme.ZumrosBrandType
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import kotlin.math.max

enum class BrandMarkSize { Small, Medium, Large }

/**
 * The ZUMROS TV mark, the one place the brand's logo is drawn.
 *
 * PLACEHOLDER: a typographic wordmark until the owner's logo arrives. Then this body draws the
 * logo's vector (`painterResource(R.drawable.zumros_logo)`) at the same sizes, and every
 * screen that shows the brand follows. Screen readers hear the app's name either way.
 */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: BrandMarkSize = BrandMarkSize.Medium) {
    val name = stringResource(R.string.app_name)
    val style = wordmarkStyle(size)
    Row(
        modifier = modifier
            .testTag(TAG_BRAND_MARK)
            .clearAndSetSemantics { contentDescription = name },
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = stringResource(R.string.brand_wordmark_name), style = style, color = ZumrosColors.TextPrimary)
        Text(text = stringResource(R.string.brand_wordmark_tv), style = style, color = ZumrosColors.Accent)
    }
}

@Composable
private fun wordmarkStyle(size: BrandMarkSize): TextStyle {
    val base = when (size) {
        BrandMarkSize.Small -> MaterialTheme.typography.titleMedium
        BrandMarkSize.Medium -> MaterialTheme.typography.headlineSmall
        BrandMarkSize.Large -> MaterialTheme.typography.displaySmall
    }
    return base.copy(fontWeight = FontWeight.SemiBold, letterSpacing = ZumrosBrandType.WORDMARK_LETTER_SPACING_EM.em)
}

/**
 * The brand's background: the base colour with one soft light in the upper left. It is drawn
 * once per size, never animated, so it costs nothing while the screen stays.
 */
fun Modifier.brandBackground(): Modifier = drawWithCache {
    val radius = max(size.width, size.height) * GLOW_RADIUS_FRACTION
    val glow = Brush.radialGradient(
        colors = listOf(ZumrosColors.BrandGlow, ZumrosColors.Transparent),
        center = Offset(size.width * GLOW_CENTER_X, size.height * GLOW_CENTER_Y),
        radius = radius,
    )
    onDrawBehind {
        drawRect(ZumrosColors.Background)
        drawRect(glow)
    }
}

private const val GLOW_RADIUS_FRACTION = 0.75f
private const val GLOW_CENTER_X = 0.2f
private const val GLOW_CENTER_Y = 0.15f

const val TAG_BRAND_MARK = "brand-mark"
