package tv.zumros.app.update

import android.content.ActivityNotFoundException

/**
 * Opens the first of [screens] the device lets this app open, with [open]; false when it has
 * none of them, as a TV built without some of Android's own screens may not.
 */
internal fun <T> openFirst(screens: List<T>, open: (T) -> Unit): Boolean = screens.any { screen ->
    try {
        open(screen)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
