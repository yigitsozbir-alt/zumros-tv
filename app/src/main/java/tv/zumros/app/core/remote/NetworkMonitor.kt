package tv.zumros.app.core.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the device has a network at all. It is false only when there is none, never because
 * a connectivity check failed: a network that blocks such checks must not stop sign-in.
 */
interface NetworkMonitor {
    val online: StateFlow<Boolean>

    /** Looks at the device's network again now, for a Try again button. */
    fun refresh()

    companion object {
        /** For builds and tests that don't follow the network. */
        val AlwaysOnline: NetworkMonitor = object : NetworkMonitor {
            override val online: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

            override fun refresh() = Unit
        }
    }
}
