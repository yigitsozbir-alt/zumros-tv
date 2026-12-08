package tv.zumros.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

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

@Composable
fun ZumrosTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ZumrosColorScheme, content = content)
}
