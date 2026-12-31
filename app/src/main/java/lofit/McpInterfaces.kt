package lofit

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.io.Closeable
import java.net.InetAddress

/** A private or CGNAT address on the cellular interface must not open LAN or VPN access. */
internal class McpInterfaces(context: Context, private val changed: () -> Unit) :
    ConnectivityManager.NetworkCallback(), Closeable {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val transports = mutableMapOf<Network, McpNetwork>()
    private val links = mutableMapOf<Network, LinkProperties>()

    @Volatile
    var addresses: Set<InetAddress> = emptySet()
        private set

    init {
        manager.registerNetworkCallback(NetworkRequest.Builder().clearCapabilities().build(), this)
    }

    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ->
                transports[network] = McpNetwork.TAILSCALE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                transports[network] = McpNetwork.LAN
            else -> transports.remove(network)
        }
        update()
    }

    override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
        links[network] = properties
        update()
    }

    override fun onLost(network: Network) {
        transports.remove(network)
        links.remove(network)
        update()
    }

    private fun update() {
        val current = buildSet {
            for ((network, kind) in transports) {
                for (link in links[network]?.linkAddresses.orEmpty()) {
                    if (McpNetwork.of(link.address) == kind) add(link.address)
                }
            }
        }
        if (current != addresses) {
            addresses = current
            changed()
        }
    }

    override fun close() = manager.unregisterNetworkCallback(this)
}
