package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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

    private val executor = Executors.newCachedThreadPool()

    /**
     * Like [isHealthy], but asks all targets at once and returns on the first answer. Used right
     * after a switch, where waiting for one slow target to time out is noticeable.
     */
    fun isHealthyFast(timeoutMs: Int = 3000): Boolean = try {
        executor.invokeAny(
            TARGETS.map { target ->
                Callable { check(probe(target, XrayConfigBuilder.SOCKS_PORT, timeoutMs)); true }
            },
            timeoutMs + 500L, TimeUnit.MILLISECONDS
        )
    } catch (e: Exception) {
        false
    }

    /** Blocking. True if at least one target answers through the currently selected server. */
    fun isHealthy(timeoutMs: Int = 4000): Boolean = latency(XrayConfigBuilder.SOCKS_PORT, timeoutMs) != null

    /** Blocking. Milliseconds for one request through the SOCKS inbound on [port], or null. */
    fun latency(port: Int, timeoutMs: Int = 4000): Long? {
        for (target in TARGETS) {
            val start = System.currentTimeMillis()
            if (probe(target, port, timeoutMs)) return System.currentTimeMillis() - start
        }
        return null
    }

    private fun probe(target: String, port: Int, timeoutMs: Int): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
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
