package com.github.mohammed_mahmoudzadeh.meow.vpn.core

import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import libXray.LibXray
import org.json.JSONObject

object XrayEngine {
    private const val TAG = "XrayEngine"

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

    /**
     * Tests a single server by making a real HTTP request through it.
     * Returns the delay in milliseconds, or -1 if failed.
     */
    fun testServer(server: ServerConfig, timeoutMs: Long = 2000): Long {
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
            Log.d(TAG, "Test response for ${server.remark}: $responseStr")
            
            val responseObj = JSONObject(responseStr)
            if (responseObj.optBoolean("success", false)) {
                // Assuming the response contains delay in ms
                responseObj.optLong("delay", -1L)
            } else {
                -1L
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to test server", e)
            -1L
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