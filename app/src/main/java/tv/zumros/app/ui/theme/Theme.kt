package tv.zumros.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import tv.zumros.app.R

private val ZumrosColorScheme = darkColorScheme(
    primary = ZumrosColors.Accent,
    onPrimary = ZumrosColors.OnAccent,
    background = ZumrosColors.Background,
    onBackground = ZumrosColors.TextPrimary,
    surface = ZumrosColors.Surface,
    onSurface = ZumrosColors.TextPrimary,
    surfaceVariant = ZumrosColors.SurfaceRaised,
    onSurfaceVariant = ZumrosColors.TextSecondary,
    error = ZumrosColors.Error,
    onError = ZumrosColors.OnAccent,
    border = ZumrosColors.Accent,
)

/** The brand's typeface (SIL Open Font License 1.1, `assets/licenses/manrope-OFL.txt`). */
val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

/** tv-material's type scale, sizes unchanged, set in Manrope. */
private val ZumrosTypography: Typography = Typography().let { base ->
    fun TextStyle.manrope() = copy(fontFamily = Manrope)
    base.copy(
        displayLarge = base.displayLarge.manrope(),
        displayMedium = base.displayMedium.manrope(),
        displaySmall = base.displaySmall.manrope(),
        headlineLarge = base.headlineLarge.manrope(),
        headlineMedium = base.headlineMedium.manrope(),
        headlineSmall = base.headlineSmall.manrope(),
        titleLarge = base.titleLarge.manrope(),
        titleMedium = base.titleMedium.manrope(),
        titleSmall = base.titleSmall.manrope(),
        bodyLarge = base.bodyLarge.manrope(),
        bodyMedium = base.bodyMedium.manrope(),
        bodySmall = base.bodySmall.manrope(),
        labelLarge = base.labelLarge.manrope(),
        labelMedium = base.labelMedium.manrope(),
        labelSmall = base.labelSmall.manrope(),
    )
}

@Composable
fun ZumrosTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ZumrosColorScheme, typography = ZumrosTypography, content = content)
}
