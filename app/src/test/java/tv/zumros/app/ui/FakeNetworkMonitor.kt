package tv.zumros.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import tv.zumros.app.core.remote.NetworkMonitor

internal class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
    override val online = MutableStateFlow(online)
    var refreshes = 0

    override fun refresh() {
        refreshes++
    }
}
