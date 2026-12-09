package tv.zumros.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * tv-material's clickable components answer the D-pad only, not touch. On a phone a tap clicks
 * them, a long press runs [onLongClick], and [interactionSource] shows the press as a held OK
 * would. Disabled, it lets touches through as if it were not there.
 */
fun Modifier.tapToClick(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(interactionSource, onClick, onLongClick) {
        detectTapGestures(
            onPress = { offset ->
                val press = PressInteraction.Press(offset)
                interactionSource.emit(press)
                val released = tryAwaitRelease()
                interactionSource.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
            },
            onLongPress = onLongClick?.let { longClick -> { longClick() } },
            onTap = { onClick() },
        )
    }
}

/** Panels drawn over the video keep touches that land on their empty parts from reaching it. */
fun Modifier.blockTouchesBelow(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        do {
            val event = awaitPointerEvent()
        } while (event.changes.any { it.pressed })
    }
}
