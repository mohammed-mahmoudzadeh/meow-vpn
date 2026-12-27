package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import java.net.Authenticator
import java.net.PasswordAuthentication
import java.security.SecureRandom

/**
 * Credentials for the loopback SOCKS inbounds, so that other apps on the device cannot use them.
 * New for every process and never stored, except in the tunnel's private config file.
 */
object LocalProxyAuth {
    val username: String = random()
    val password: String = random()

    init {
        // The only way HttpURLConnection can pass credentials to a SOCKS proxy.
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? {
                val local = requestingSite?.isLoopbackAddress == true || requestingHost == "127.0.0.1"
                val ours = requestingPort == XrayConfigBuilder.SOCKS_PORT ||
                    requestingPort in XrayConfigBuilder.PROBE_PORTS
                return if (local && ours) {
                    PasswordAuthentication(username, password.toCharArray())
                } else {
                    null
                }
            }
        })
    }

    private fun random(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
