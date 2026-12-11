package tv.zumros.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import tv.zumros.app.ui.LocalScreenLayout

/**
 * Whether focus is drawn. A screen driven with the remote always draws it. On a touch screen
 * nothing points with focus until a key moves it, as with a keyboard attached; until then the
 * border and the lighter fill would only mark an item nobody chose.
 */
internal fun focusDrawn(touchLayout: Boolean, keyboardMode: Boolean): Boolean = !touchLayout || keyboardMode

@Composable
fun focusShown(): Boolean = focusDrawn(
    touchLayout = LocalScreenLayout.current.touch,
    keyboardMode = LocalInputModeManager.current.inputMode == InputMode.Keyboard,
)
