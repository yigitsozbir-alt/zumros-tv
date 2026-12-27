package tv.zumros.app.ui.watch

import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.core.watch.RoomTuner

/** The one player as Watch Party reaches it, given out by `MainViewModel`. */
interface RoomPlayer : RoomTuner {
    var listener: Listener?

    /** The channel plays on without its sound while the viewer speaks into the remote. */
    fun quiet(on: Boolean)

    /** The server has signed this device out: the app forgets the account and asks to sign in. */
    fun onSessionEnded()

    interface Listener {
        /** The viewer presses on to another channel. It is tuned once the presses settle. */
        fun onLeaving()

        /** Another channel is tuned and has no picture yet, or none is any more; [byViewer] when the viewer chose it. */
        fun onTuned(byViewer: Boolean)

        /** [channel] shows its first picture; [byViewer] when the viewer chose it just now. */
        fun onPlaying(channel: RoomChannel, byViewer: Boolean)

        /** The player has given up on the channel it was on: it shows no picture. */
        fun onGaveUp()

        /** A mandatory update stands in front of the app and holds the player, or no longer does. */
        fun onHeld(held: Boolean)

        /** The channel list was loaded, refreshed or edited. */
        fun onListChanged()
    }
}
