package com.github.mohammed_mahmoudzadeh.meow.vpn.core

import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import libXray.LibXray
import org.json.JSONArray
import org.json.JSONObject

object XrayEngine {
    private const val TAG = "XrayEngine"
    private const val MAX_BATCH_SIZE = 5 // libXray limit per request

    /**
     * Xray is one shared core. Hold this around every start/stop sequence and ping.
     * [stop] alone may be called without it, so that disconnecting never has to wait.
     */
    val mutex = Mutex()

    /** The local subnets the running LAN inbound accepts. */
    @Volatile
    var appliedLanSubnets: List<String> = emptyList()
        private set

    fun start(server: ServerConfig): Boolean {
        return try {
            val configJson = XrayConfigBuilder.build(server)
            val requestJson = """{"apiVersion":3,"method":"runXray","payload":{"xrayJson":${escapeJson(configJson)}}}"""
            val response = LibXray.invoke(requestJson)
            Log.i(TAG, "Start response: $response")
            response.contains("\"success\":true")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Xray", e)
            false
        }
    }

    fun startWithBalancer(
        servers: List<ServerConfig>,
        lanShareEnabled: Boolean = false,
        lanSharePassword: String? = null,
        lanShareRequireAuth: Boolean = true,
        geoDir: String? = null
    ): Boolean {
        return try {
            if (servers.isEmpty()) return false
            
            val lan = LanShareManager.localNetworks()
            appliedLanSubnets = lan.subnets
            val configJson = XrayConfigBuilder.buildWithBalancer(
                servers, lanShareEnabled, lanSharePassword, lanShareRequireAuth, geoDir,
                lan.subnets, lan.ownAddresses
            )
            val requestJson = """{"apiVersion":3,"method":"runXray","payload":{"xrayJson":${escapeJson(configJson)}}}"""
            val response = LibXray.invoke(requestJson)
            Log.i(TAG, "Start with Balancer response: $response")
            response.contains("\"success\":true")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Xray with Balancer", e)
            false
        }
    }

    fun stop(): Boolean {
        return try {
            val response = LibXray.invoke("""{"apiVersion":3,"method":"stopXray"}""")
            Log.i(TAG, "Stop response: $response")
            response.contains("\"success\":true")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop Xray", e)
            false
        }
    }

    fun pingOnly(server: ServerConfig, timeoutMs: Long = 2000): Long {
        return try {
            val configJson = XrayConfigBuilder.build(server)
            val payload = JSONObject()
            payload.put("xrayJson", configJson)
            payload.put("url", "http://www.gstatic.com/generate_204")
            payload.put("timeout", timeoutMs)

            val request = JSONObject()
            request.put("apiVersion", 3)
            request.put("method", "testXray")
            request.put("payload", payload)

            val responseStr = LibXray.invoke(request.toString())
            val responseObj = JSONObject(responseStr)
            if (responseObj.optBoolean("success", false)) {
                responseObj.optLong("delay", -1L)
            } else {
                -1L
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to ping server", e)
            -1L
        }
    }

    /**
     * Stops between batches when the caller is cancelled or [shouldContinue] turns false, and
     * then returns only what was tested.
     */
    suspend fun pingChunk(
        servers: List<ServerConfig>,
        timeoutSeconds: Int = 5,
        shouldContinue: () -> Boolean = { true }
    ): List<Pair<ServerConfig, Long>> {
        val allResults = mutableListOf<Pair<ServerConfig, Long>>()
        val batches = servers.chunked(MAX_BATCH_SIZE)

        for ((index, batch) in batches.withIndex()) {
            val results = mutex.withLock {
                currentCoroutineContext().ensureActive()
                if (!shouldContinue()) return allResults
                Log.d(TAG, "Pinging batch ${index + 1}/${batches.size} (${batch.size} servers)")
                executeSinglePingBatch(batch, timeoutSeconds)
            }
            currentCoroutineContext().ensureActive()
            Log.d(TAG, "Batch ${index + 1} results: $results")
            allResults.addAll(results)

            if (index < batches.size - 1) delay(300)
        }
        return allResults
    }

    private fun executeSinglePingBatch(servers: List<ServerConfig>, timeoutSeconds: Int): List<Pair<ServerConfig, Long>> {
        return try {
            val configsArray = JSONArray()
            for (server in servers) {
                val item = JSONObject()
                item.put("xrayJson", XrayConfigBuilder.build(server))
                item.put("outboundTag", "proxy")
                configsArray.put(item)
            }

            val payload = JSONObject()
            payload.put("configs", configsArray)
            payload.put("timeout", timeoutSeconds)
            payload.put("url", "http://www.gstatic.com/generate_204")
            payload.put("warm", false)

            val request = JSONObject()
            request.put("apiVersion", 3)
            request.put("method", "pingBatch")
            request.put("payload", payload)

            val responseStr = LibXray.invoke(request.toString())
            Log.d(TAG, "Raw pingBatch response: $responseStr")
            
            val responseObj = JSONObject(responseStr)
            
            if (!responseObj.optBoolean("success", false)) {
                Log.e(TAG, "PingBatch failed: ${responseObj.optString("error")}")
                return emptyList()
            }

            // FIX: The results are inside data.results, not directly in data
            val dataObj = responseObj.optJSONObject("data")
            val resultsArray = dataObj?.optJSONArray("results")
            
            if (resultsArray == null) {
                Log.e(TAG, "PingBatch results array is null")
                return emptyList()
            }

            val results = mutableListOf<Pair<ServerConfig, Long>>()
            for (i in 0 until resultsArray.length()) {
                val res = resultsArray.getJSONObject(i)
                val success = res.optBoolean("success", false)
                val delay = res.optLong("delay", -1L)
                if (i < servers.size) {
                    results.add(Pair(servers[i], if (success) delay else -1L))
                }
            }
            results
        } catch (e: Exception) {
            Log.e(TAG, "Failed to execute ping batch", e)
            emptyList()
        }
    }

    private fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 16)
        sb.append('"')
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
