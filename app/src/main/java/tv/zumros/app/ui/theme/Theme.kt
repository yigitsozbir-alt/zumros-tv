package tv.zumros.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import tv.zumros.app.R

/** tv-material's own components read these; screens use [ZumrosColors]. */
private fun colorSchemeOf(palette: ZumrosPalette) = darkColorScheme(
    primary = palette.accent,
    onPrimary = palette.onAccent,
    background = palette.background,
    onBackground = palette.textPrimary,
    surface = palette.surface,
    onSurface = palette.textPrimary,
    surfaceVariant = palette.surfaceRaised,
    onSurfaceVariant = palette.textSecondary,
    error = ZumrosColors.Error,
    onError = palette.onAccent,
    border = palette.accent,
)

/** The brand's typeface (SIL Open Font License 1.1, `assets/licenses/manrope-OFL.txt`). */
val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

/**
 * The type scale every screen uses, read from the owner's reference screens: bold titles,
 * semibold names, medium labels, regular supporting text. Nothing is smaller than 12 sp, the
 * least that stays legible from across a room.
 */
object ZumrosType {
    /** A screen's headline and the clock. */
    val Display = style(FontWeight.Bold, size = 28, lineHeight = 36)

    /** A panel's or dialog's title, the banner's channel name. */
    val Title = style(FontWeight.Bold, size = 22, lineHeight = 28)

    /** A button's and a field's text, a tile's letter, the heading of a dialog's step. */
    val Heading = style(FontWeight.SemiBold, size = 17, lineHeight = 22)

    /** Running text and values. */
    val Body = style(FontWeight.Normal, size = 15, lineHeight = 22)

    /** An entry of a list or a menu: a channel's name in a row, a dialog's action, a section of the settings, a key. */
    val Menu = style(FontWeight.Medium, size = 17, lineHeight = 22)

    /** Channel numbers, an action's or a setting's name and value, keys. */
    val Label = style(FontWeight.Medium, size = 15, lineHeight = 20)

    /** A row's second line, counts and hints. */
    val Caption = style(FontWeight.Normal, size = 12, lineHeight = 16)

    /** The banner's channel number. */
    val Numeral = style(FontWeight.Bold, size = 27, lineHeight = 32)

    /** The pairing code, spaced a little to be read out from across a room. */
    val Code = style(FontWeight.Medium, size = 40, lineHeight = 48)
        .copy(letterSpacing = ZumrosBrandType.PAIRING_CODE_LETTER_SPACING_EM.em)

    /** The wordmark beside the symbol (small, medium) and under it on the splash (large). */
    val WordmarkSmall = wordmark(size = 18, lineHeight = 24)
    val WordmarkMedium = wordmark(size = 28, lineHeight = 36)
    val WordmarkLarge = wordmark(size = 52, lineHeight = 60)

    private fun style(weight: FontWeight, size: Int, lineHeight: Int) =
        TextStyle(fontFamily = Manrope, fontWeight = weight, fontSize = size.sp, lineHeight = lineHeight.sp)

    private fun wordmark(size: Int, lineHeight: Int) =
        style(FontWeight.SemiBold, size, lineHeight).copy(letterSpacing = ZumrosBrandType.WORDMARK_LETTER_SPACING_EM.em)
}

/** tv-material's own components read these; screens use [ZumrosType]. */
private val ZumrosTypography: Typography = Typography().let { base ->
    fun TextStyle.manrope() = copy(fontFamily = Manrope)
    base.copy(
        displayLarge = base.displayLarge.manrope(),
        displayMedium = base.displayMedium.manrope(),
        displaySmall = base.displaySmall.manrope(),
        headlineLarge = base.headlineLarge.manrope(),
        headlineMedium = base.headlineMedium.manrope(),
        headlineSmall = base.headlineSmall.manrope(),
        titleLarge = ZumrosType.Title,
        titleMedium = ZumrosType.Heading,
        titleSmall = ZumrosType.Label,
        bodyLarge = ZumrosType.Body,
        bodyMedium = ZumrosType.Body,
        bodySmall = ZumrosType.Caption,
        labelLarge = ZumrosType.Label,
        labelMedium = ZumrosType.Caption,
        labelSmall = ZumrosType.Caption,
    )
}

/** The app's look in [palette]'s colours. A part of the screen with another identity nests its own. */
@Composable
fun ZumrosTheme(palette: ZumrosPalette = RosePalette, content: @Composable () -> Unit) {
    val scheme = remember(palette) { colorSchemeOf(palette) }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = ZumrosTypography, content = content)
    }
}
