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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.tv.material3.Text
import tv.zumros.app.R
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosType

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
        Column(semantics, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceS)) {
            BrandSymbol(size)
            Wordmark(size)
        }
    } else {
        val gap = if (size == BrandMarkSize.Small) ZumrosDimens.SpaceS else ZumrosDimens.SpaceSm
        Row(semantics, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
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

/** "ZUMROS" and "TV" a word space apart, which grows with the letters. */
@Composable
private fun Wordmark(size: BrandMarkSize) {
    val style = when (size) {
        BrandMarkSize.Small -> ZumrosType.WordmarkSmall
        BrandMarkSize.Medium -> ZumrosType.WordmarkMedium
        BrandMarkSize.Large -> ZumrosType.WordmarkLarge
    }
    val gap = when (size) {
        BrandMarkSize.Small -> ZumrosDimens.SpaceXs
        BrandMarkSize.Medium -> ZumrosDimens.SpaceS
        BrandMarkSize.Large -> ZumrosDimens.SpaceSm
    }
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        Text(text = stringResource(R.string.brand_wordmark_name), style = style, color = ZumrosColors.TextPrimary)
        Text(text = stringResource(R.string.brand_wordmark_tv), style = style, color = ZumrosColors.Accent)
    }
}

private const val SYMBOL_ASPECT = 100f / 80f

const val TAG_BRAND_MARK = "brand-mark"
