package tv.zumros.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent

/** The keys of a remote, by what they do; the target stick's remote has all but Menu. */
internal enum class Remote(val key: Key) {
    Up(Key.DirectionUp),
    Down(Key.DirectionDown),
    Left(Key.DirectionLeft),
    Right(Key.DirectionRight),
    Ok(Key.DirectionCenter),
    Menu(Key.Menu),
}

/**
 * A key event as a remote sends it. A held key repeats its press with a rising [repeat] count
 * before it is released, which is what tells a long press from a short one.
 */
internal fun remoteKey(action: Int, keyCode: Int, repeat: Int = 0) = KeyEvent(AndroidKeyEvent(0L, 0L, action, keyCode, repeat))

internal fun okEvent(action: Int, repeat: Int = 0) = remoteKey(action, AndroidKeyEvent.KEYCODE_DPAD_CENTER, repeat)
