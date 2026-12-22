package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/** Tiny end-to-end check of the running tunnel: one 204 request through the local proxy. */
object ConnectionProbe {
    private const val TAG = "ConnectionProbe"

    // Two independent hosts so one blocked or down target is not mistaken for a dead server.
    // HTTPS on purpose: Android blocks cleartext HTTP from this app (targetSdk 28+), which makes
    // every probe fail instantly with "Cleartext HTTP traffic ... not permitted".
    private val TARGETS = listOf(
        "https://www.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204"
    )

    /** Blocking. True if at least one target answers through the currently selected server. */
    fun isHealthy(timeoutMs: Int = 4000): Boolean = TARGETS.any { probe(it, timeoutMs) }

    private fun probe(target: String, timeoutMs: Int): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", XrayConfigBuilder.SOCKS_PORT))
            connection = URL(target).openConnection(proxy) as HttpURLConnection
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.responseCode == 204
        } catch (e: Exception) {
            Log.d(TAG, "Probe of ${target.substringAfter("//").substringBefore("/")} failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        } finally {
            connection?.disconnect()
        }
    }
}
