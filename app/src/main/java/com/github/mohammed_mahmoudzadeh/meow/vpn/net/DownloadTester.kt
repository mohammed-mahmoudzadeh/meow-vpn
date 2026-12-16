package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

object DownloadTester {
    private const val TAG = "DownloadTester"
    private const val TEST_URL = "https://speed.cloudflare.com/__down?bytes=10000"

    fun testSpeed(): Double {
        return try {
            val startTime = System.currentTimeMillis()
            val url = URL(TEST_URL)
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            connection.requestMethod = "GET"

            var bytesRead = 0
            connection.inputStream.use { input ->
                val buffer = ByteArray(1024)
                var len: Int
                while (input.read(buffer).also { len = it } > 0) {
                    bytesRead += len
                }
            }

            val endTime = System.currentTimeMillis()
            val timeTakenMs = endTime - startTime
            
            if (timeTakenMs > 0) {
                val speedKBps = (bytesRead.toDouble() / 1024.0) / (timeTakenMs.toDouble() / 1000.0)
                Log.d(TAG, "Downloaded $bytesRead bytes in ${timeTakenMs}ms -> $speedKBps KB/s")
                speedKBps
            } else {
                0.0
            }
        } catch (e: Exception) {
            Log.e(TAG, "Speed test failed", e)
            0.0
        }
    }
}
