package tv.zumros.app.ui.components

import androidx.compose.ui.focus.FocusRequester

/** A target that left composition meanwhile is not worth a crash; focus then stays where it is. */
fun requestSafely(requester: FocusRequester) {
    try {
        requester.requestFocus()
    } catch (e: IllegalStateException) {
        // Not attached: nothing to focus.
    }
}
