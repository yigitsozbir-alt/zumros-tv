package tv.zumros.app

/**
 * Whether this run signs in by pairing, as release builds do. A build made to pair always
 * does. A debug build also does when it is started that way, so the UI showcase can show the
 * release build's first screen against a local server. The request can only take the password
 * form away, and only a debuggable build that has the form ever reads it.
 */
internal fun signsInByPairing(builtToPair: Boolean, debuggable: Boolean, requested: () -> Boolean): Boolean =
    builtToPair || (debuggable && requested())
