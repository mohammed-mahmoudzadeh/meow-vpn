package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object LanShareManager {
    const val USERNAME = "meow"
    const val PORT = 1080

    private const val PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private const val PASSWORD_LENGTH = 12

    fun generatePassword(): String {
        val random = SecureRandom()
        val sb = StringBuilder(PASSWORD_LENGTH)
        repeat(PASSWORD_LENGTH) {
            sb.append(PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)])
        }
        return sb.toString()
    }

    // Wi-Fi, hotspot, Ethernet, USB and Bluetooth tethering; never mobile data or the tunnel.
    private val LAN_INTERFACE = Regex("^(wlan|swlan|ap|softap|eth|rndis|usb|ncm|bt-pan|p2p).*")

    class LocalNetworks(val subnets: List<String>, val ownAddresses: List<String>)

    /** The subnets this device is directly attached to, and its own addresses on them. */
    fun localNetworks(): LocalNetworks = try {
        val addresses = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && LAN_INTERFACE.matches(it.name) }
            .flatMap { it.interfaceAddresses }
        val subnets = mutableListOf<String>()
        val own = mutableListOf<String>()
        for (item in addresses) {
            val ip = item.address?.hostAddress?.substringBefore('%') ?: continue
            val prefix = item.networkPrefixLength.toInt()
            // A zero or nonsense prefix would open the proxy to everyone.
            if (prefix < 8) continue
            subnets.add("$ip/$prefix")
            own.add(ip)
        }
        LocalNetworks(subnets.distinct().sorted(), own.distinct().sorted())
    } catch (e: Exception) {
        LocalNetworks(emptyList(), emptyList())
    }

    /**
     * Returns this device's IPv4 address on the local network.
     *
     * While the VPN is up, `activeNetwork` is the VPN itself (tun, 10.10.14.1), which is
     * useless to other devices, so we look at the underlying Wi-Fi / Ethernet networks instead.
     */
    @Suppress("DEPRECATION") // allNetworks is deprecated on API 31+ but still the simplest snapshot
    fun getLocalIpAddress(context: Context): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            try {
                for (network in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(network) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val isLan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (!isLan) continue

                    val props = cm.getLinkProperties(network) ?: continue
                    val ip = props.linkAddresses
                        .map { it.address }
                        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    if (ip != null) return ip.hostAddress
                }
            } catch (e: Exception) {
                // SecurityException / stale network handles on some OEM builds: use the fallback.
            }
        }

        // Hotspot interfaces are not exposed as a Network, so scan the interfaces directly.
        return try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") && !it.name.startsWith("rmnet") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }
}
