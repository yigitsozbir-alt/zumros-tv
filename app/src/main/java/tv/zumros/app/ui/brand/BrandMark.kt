package tv.zumros.app.ui.brand

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
 * The ZUMROS TV logo, the one place it is drawn: the Z symbol and the wordmark, side by side,
 * or the symbol above the wordmark when [stacked] (the splash). The symbol is a vector
 * (`R.drawable.brand_symbol`, `assets/branding/`); the wordmark is set in Manrope SemiBold,
 * "ZUMROS" in white and "TV" in rose gold, as in the owner's exports.
 * Screen readers hear the app's name.
 */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: BrandMarkSize = BrandMarkSize.Medium, stacked: Boolean = false) {
    val name = stringResource(R.string.app_name)
    val semantics = modifier
        .testTag(TAG_BRAND_MARK)
        .clearAndSetSemantics { contentDescription = name }
    if (stacked) {
        Column(semantics, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceL)) {
            BrandSymbol(size)
            Wordmark(size)
        }
    } else {
        Row(semantics, horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM), verticalAlignment = Alignment.CenterVertically) {
            BrandSymbol(size)
            Wordmark(size)
        }
    }
}

@Composable
private fun BrandSymbol(size: BrandMarkSize) {
    val height = when (size) {
        BrandMarkSize.Small -> ZumrosDimens.BrandSymbolSmall
        BrandMarkSize.Medium -> ZumrosDimens.BrandSymbolMedium
        BrandMarkSize.Large -> ZumrosDimens.BrandSymbolLarge
    }
    Image(
        painter = painterResource(R.drawable.brand_symbol),
        contentDescription = null,
        modifier = Modifier.height(height).aspectRatio(SYMBOL_ASPECT),
    )
}

@Composable
private fun Wordmark(size: BrandMarkSize) {
    val style = wordmarkStyle(size)
    Row(horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
        Text(text = stringResource(R.string.brand_wordmark_name), style = style, color = ZumrosColors.TextPrimary)
        Text(text = stringResource(R.string.brand_wordmark_tv), style = style, color = ZumrosColors.Accent)
    }
}

@Composable
private fun wordmarkStyle(size: BrandMarkSize): TextStyle {
    val base = when (size) {
        BrandMarkSize.Small -> MaterialTheme.typography.titleLarge
        BrandMarkSize.Medium -> MaterialTheme.typography.headlineMedium
        BrandMarkSize.Large -> MaterialTheme.typography.displayMedium
    }
    return base.copy(fontWeight = FontWeight.SemiBold, letterSpacing = ZumrosBrandType.WORDMARK_LETTER_SPACING_EM.em)
}

/**
 * The brand's background: the base colour, one soft light in the upper left and two still
 * lines across the bottom, as in the owner's reference screens. Built once per size and never
 * animated, so it costs nothing while the screen stays.
 */
fun Modifier.brandBackground(): Modifier = drawWithCache {
    val radius = max(size.width, size.height) * GLOW_RADIUS_FRACTION
    val glow = Brush.radialGradient(
        colors = listOf(ZumrosColors.BrandGlow, ZumrosColors.Transparent),
        center = Offset(size.width * GLOW_CENTER_X, size.height * GLOW_CENTER_Y),
        radius = radius,
    )
    val w = size.width
    val h = size.height
    val waves = WAVES.map { (start, end, lift) ->
        Path().apply {
            moveTo(0f, h * start)
            cubicTo(w * 0.35f, h * (start - lift), w * 0.6f, h * (end + lift), w, h * end)
        }
    }
    val stroke = Stroke(width = h * WAVE_STROKE_FRACTION)
    onDrawBehind {
        drawRect(ZumrosColors.Background)
        drawRect(glow)
        waves.forEach { drawPath(it, ZumrosColors.BrandWave, style = stroke) }
    }
}

/** Each wave: its height at the left and right edges, and how far its curve bends (fractions of the height). */
private val WAVES = listOf(Triple(0.86f, 0.70f, 0.10f), Triple(0.95f, 0.80f, 0.08f))
private const val WAVE_STROKE_FRACTION = 0.0025f
private const val SYMBOL_ASPECT = 100f / 80f
private const val GLOW_RADIUS_FRACTION = 0.75f
private const val GLOW_CENTER_X = 0.2f
private const val GLOW_CENTER_Y = 0.15f

const val TAG_BRAND_MARK = "brand-mark"
