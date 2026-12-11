package tv.zumros.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.tv.material3.Text
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosShapes
import tv.zumros.app.ui.theme.ZumrosType

/**
 * The only text field style. OK opens the on-screen keyboard; the keyboard's action key
 * ([imeAction] Go, Done or Search) closes it and calls [onImeAction]. Next moves focus on.
 * Up and Down always leave the field: it has a single line to move in.
 */
@Composable
fun ZumrosTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    password: Boolean = false,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val submit: () -> Unit = {
        keyboard?.hide()
        onImeAction()
    }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = ZumrosType.Heading.copy(color = ZumrosColors.TextPrimary),
        cursorBrush = SolidColor(ZumrosColors.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { submit() }, onDone = { submit() }, onSearch = { submit() }),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            // Some TV remotes send OK as ENTER rather than DPAD_CENTER; both should open the keyboard.
            .onPreviewKeyEvent { event ->
                val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                when {
                    select && event.type == KeyEventType.KeyUp -> {
                        keyboard?.show()
                        true
                    }

                    // The text field moves focus itself only for keys from a device it knows to be
                    // a D-pad; a remote that reports itself as a keyboard would move the cursor instead.
                    event.key == Key.DirectionDown || event.key == Key.DirectionUp -> {
                        if (event.type == KeyEventType.KeyDown) {
                            focusManager.moveFocus(if (event.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up)
                        }
                        true
                    }

                    else -> false
                }
            }
            .heightIn(min = ZumrosDimens.FieldHeight)
            .border(
                width = if (focused) ZumrosDimens.FocusBorder else ZumrosDimens.BorderThin,
                color = if (focused) ZumrosColors.Accent else ZumrosColors.SurfaceRaised,
                shape = ZumrosShapes.Card,
            )
            .background(if (focused) ZumrosColors.SurfaceFocused else ZumrosColors.SurfaceRaised, ZumrosShapes.Card)
            .padding(horizontal = ZumrosDimens.SpaceM, vertical = ZumrosDimens.SpaceS),
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = ZumrosType.Body,
                        color = ZumrosColors.TextSecondary,
                        maxLines = 1,
                    )
                }
                innerTextField()
            }
        },
    )
}
