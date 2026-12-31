package lofit

import java.net.Inet4Address
import java.net.InetAddress

enum class McpTransport(val label: String) {
    OFF("Off"),
    HTTP("HTTP"),
    HTTPS("HTTPS"),
}

enum class McpNetwork(val label: String) {
    LOCAL("Localhost / USB"),
    LAN("Private LAN"),
    // LEGACY: The enum name is part of the stored protocol setting.
    TAILSCALE("VPN");

    companion object {
        val vpnRanges = listOf("100.64.0.0/10", "fd7a:115c:a1e0::/48")

        fun of(address: InetAddress): McpNetwork? {
            if (address.isLoopbackAddress) return LOCAL
            if (address is Inet4Address && address.isSiteLocalAddress) return LAN
            val bytes = address.address.map { it.toInt() and 255 }
            return when {
                bytes.size == 4 && bytes[0] == 100 && bytes[1] in 64..127 -> TAILSCALE
                bytes.size == 16 && bytes.take(6) == listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0) ->
                    TAILSCALE
                else -> null
            }
        }
    }
}

internal fun Map<McpNetwork, McpTransport>.transport(
    local: InetAddress,
    remote: InetAddress,
): McpTransport {
    val network = McpNetwork.of(local) ?: return McpTransport.OFF
    if (network != McpNetwork.of(remote)) return McpTransport.OFF
    return this[network] ?: McpTransport.OFF
}

internal fun Map<McpNetwork, McpTransport>.urls(
    port: Int,
    addresses: Set<InetAddress>,
): List<String> =
    (listOf(InetAddress.getByName("127.0.0.1")) + addresses).mapNotNull { address ->
        val mode = this[McpNetwork.of(address)] ?: return@mapNotNull null
        if (mode == McpTransport.OFF) return@mapNotNull null
        val host = address.hostAddress!!.substringBefore('%')
        "${mode.name.lowercase()}://${if (':' in host) "[$host]" else host}:$port/mcp"
    }
