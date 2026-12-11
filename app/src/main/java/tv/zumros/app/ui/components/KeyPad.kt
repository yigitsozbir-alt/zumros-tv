package tv.zumros.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/** One key of an on-screen keyboard: a [label] or an [icon], [span] columns wide. */
@Immutable
data class PadKey(
    val id: String,
    val label: String? = null,
    @DrawableRes val icon: Int? = null,
    val span: Int = 1,
    /** What a screen reader says for a key that shows only a drawing. */
    val description: String? = null,
    /** The key that completes the entry carries the accent, as a primary button does. */
    val primary: Boolean = false,
)

/**
 * A keyboard for the remote: the arrows move from key to key by their place on the grid and OK
 * presses the focused one. A TV remote has no letters, and the system keyboard would cover the
 * results it is typing for. [firstKeyFocus] is given to the first key. With [stretch] the keys
 * share the width they are given, each by its span.
 */
@Composable
fun KeyPad(
    rows: List<List<PadKey>>,
    onKey: (PadKey) -> Unit,
    modifier: Modifier = Modifier,
    keyWidth: Dp = ZumrosDimens.KeySize,
    keyHeight: Dp = ZumrosDimens.KeySize,
    stretch: Boolean = false,
    focusable: Boolean = true,
    firstKeyFocus: FocusRequester? = null,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ZumrosDimens.KeyGap)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(
                modifier = if (stretch) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.KeyGap),
            ) {
                row.forEachIndexed { column, padKey ->
                    val first = rowIndex == 0 && column == 0 && firstKeyFocus != null
                    val size = if (stretch) {
                        Modifier.weight(padKey.span.toFloat()).height(keyHeight)
                    } else {
                        Modifier.size(width = keyWidth * padKey.span + ZumrosDimens.KeyGap * (padKey.span - 1), height = keyHeight)
                    }
                    FocusCard(
                        onClick = { onKey(padKey) },
                        focusable = focusable,
                        container = ZumrosColors.SurfaceRaised,
                        contentColor = if (padKey.primary) ZumrosColors.Accent else ZumrosColors.TextPrimary,
                        focusedContentColor = if (padKey.primary) ZumrosColors.Accent else ZumrosColors.TextPrimary,
                        modifier = (if (first) Modifier.focusRequester(requireNotNull(firstKeyFocus)) else Modifier)
                            .then(size)
                            .testTag(keyTag(padKey.id))
                            .semantics { padKey.description?.let { contentDescription = it } },
                    ) {
                        if (padKey.icon != null) {
                            ZumrosIcon(padKey.icon, Modifier.align(Alignment.Center))
                        } else {
                            Text(
                                text = padKey.label.orEmpty(),
                                style = ZumrosType.Label,
                                maxLines = 1,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * What has been typed, where a text field would be: the keys do the typing, so it never takes
 * focus. The rose-gold outline marks it as the place the keys write to.
 */
@Composable
fun TypedDisplay(
    text: String,
    placeholder: String,
    description: String,
    modifier: Modifier = Modifier,
    @DrawableRes leadingIcon: Int? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(ZumrosDimens.FieldHeight)
            .border(ZumrosDimens.BorderThin, ZumrosColors.Accent, ZumrosShapes.Card)
            .background(ZumrosColors.SurfaceRaised, ZumrosShapes.Card)
            .padding(horizontal = ZumrosDimens.SpaceM)
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceSm),
    ) {
        if (leadingIcon != null) ZumrosIcon(leadingIcon, tint = ZumrosColors.TextSecondary)
        if (text.isEmpty()) {
            Text(text = placeholder, style = ZumrosType.Body, color = ZumrosColors.TextSecondary, maxLines = 1)
        } else {
            // The end of a long entry stays in view: that is where the next key writes.
            Text(
                text = text,
                style = ZumrosType.Menu,
                color = ZumrosColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
    }
}

/**
 * A keyboard that is plugged in, or `adb shell input text`, types too: a printable key calls
 * [onCharacter] and Backspace [onDelete]. Arrows, OK and Back are left to the focus system.
 */
fun typedKey(event: KeyEvent, accepts: (Char) -> Boolean, onCharacter: (Char) -> Unit, onDelete: () -> Unit): Boolean {
    if (event.key == Key.Backspace || event.key == Key.Delete) {
        if (event.type == KeyEventType.KeyDown) onDelete()
        return true
    }
    val code = event.nativeKeyEvent.unicodeChar
    if (code == 0 || Character.isISOControl(code) || !Character.isBmpCodePoint(code)) return false
    val character = code.toChar()
    if (!accepts(character)) return false
    if (event.type == KeyEventType.KeyDown) onCharacter(character)
    return true
}

fun keyTag(id: String) = "key:$id"
