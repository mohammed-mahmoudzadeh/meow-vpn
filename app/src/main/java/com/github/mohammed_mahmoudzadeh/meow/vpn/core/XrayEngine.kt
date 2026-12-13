package com.github.mohammed_mahmoudzadeh.meow.vpn.core

import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import libXray.LibXray
import org.json.JSONArray
import org.json.JSONObject

object XrayEngine {
    private const val TAG = "XrayEngine"
    private const val MAX_BATCH_SIZE = 5 // libXray limit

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

    fun pingBatch(servers: List<ServerConfig>, timeoutMs: Long = 3000, url: String = "http://www.gstatic.com/generate_204"): List<Pair<ServerConfig, Long>> {
        if (servers.isEmpty()) return emptyList()

        val allResults = mutableListOf<Pair<ServerConfig, Long>>()
        val chunks = servers.chunked(MAX_BATCH_SIZE)
        
        for ((index, chunk) in chunks.withIndex()) {
            Log.d(TAG, "Pinging batch ${index + 1}/${chunks.size} (${chunk.size} servers)")
            val chunkResults = executeSinglePingBatch(chunk, timeoutMs, url)
            Log.d(TAG, "Batch ${index + 1} finished. Results: ${chunkResults.size}")
            allResults.addAll(chunkResults)
        }

        return allResults
    }

    private fun executeSinglePingBatch(servers: List<ServerConfig>, timeoutMs: Long, url: String): List<Pair<ServerConfig, Long>> {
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
            payload.put("timeout", timeoutMs)
            payload.put("url", url)
            payload.put("warm", false)

            val request = JSONObject()
            request.put("apiVersion", 3)
            request.put("method", "pingBatch")
            request.put("payload", payload)

            val responseStr = LibXray.invoke(request.toString())
            
            val responseObj = JSONObject(responseStr)
            if (!responseObj.optBoolean("success", false)) {
                Log.e(TAG, "PingBatch failed: ${responseObj.optString("error")}")
                return emptyList()
            }

            val dataArray = responseObj.optJSONArray("data")
            if (dataArray == null) return emptyList()

            val results = mutableListOf<Pair<ServerConfig, Long>>()
            for (i in 0 until dataArray.length()) {
                val res = dataArray.getJSONObject(i)
                val success = res.optBoolean("success", false)
                val delay = if (success) res.optLong("delay", -1) else -1L
                if (i < servers.size) {
                    results.add(Pair(servers[i], delay))
                }
            }
            results
        } catch (e: Exception) {
            Log.e(TAG, "Failed to execute single pingBatch", e)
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