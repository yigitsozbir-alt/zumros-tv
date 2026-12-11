package tv.zumros.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * A channel's first letter in blush on a tile: what stands in a logo's place. It needs no
 * network and no image memory; channel logos (Milestone 2) will draw over the same slot.
 */
@Composable
fun ChannelMonogram(name: String, size: Dp, modifier: Modifier = Modifier, style: TextStyle = ZumrosType.Heading) {
    Box(
        modifier = modifier
            .size(size)
            .background(ZumrosColors.Tile, ZumrosShapes.Tile),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = monogramOf(name),
            style = style.copy(fontWeight = FontWeight.Bold),
            color = ZumrosColors.AccentSoft,
            maxLines = 1,
        )
    }
}

/** The first letter or digit of [name], upper-cased the Turkish way; a dot when it has none. */
internal fun monogramOf(name: String): String {
    val first = name.firstOrNull { it.isLetterOrDigit() } ?: return "·"
    return first.toString().uppercase(java.util.Locale.forLanguageTag("tr"))
}
