package tv.zumros.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tv.zumros.app.core.remote.NetworkMonitor

/**
 * Follows the device's default network with a callback, for the app's lifetime; nothing polls.
 * Only a network's presence counts, not Android's validation of it, which fails on networks
 * that block Google's check although the owner's server and streams are reachable.
 */
class AndroidNetworkMonitor(context: Context) : NetworkMonitor {

    private val connectivity: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)
    private val state = MutableStateFlow(currentlyOnline())
    override val online: StateFlow<Boolean> = state.asStateFlow()

    init {
        // Without a callback the app behaves as before: always online.
        runCatching {
            connectivity?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        state.value = true
                    }

                    override fun onLost(network: Network) {
                        state.value = false
                    }
                },
            )
        }
    }

    override fun refresh() {
        state.value = currentlyOnline()
    }

    private fun currentlyOnline(): Boolean {
        val manager = connectivity ?: return true
        return runCatching {
            val network = manager.activeNetwork ?: return@runCatching false
            manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(true)
    }
}
