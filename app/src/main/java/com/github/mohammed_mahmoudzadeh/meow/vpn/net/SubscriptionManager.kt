package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.content.Context
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.SubscriptionParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object SubscriptionManager {
    private const val TAG = "SubscriptionManager"

    suspend fun updateSubscription(url: String, context: Context): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                Log.i(TAG, "Fetching subscription from: $url")
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.requestMethod = "GET"
                connection.setRequestProperty("User-Agent", "MeowVPN/1.0")

                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    val content = connection.inputStream.bufferedReader().use { it.readText() }
                    val servers = SubscriptionParser.parseSubscriptionContent(content)
                    
                    if (servers.isNotEmpty()) {
                        val prefs = ServerPreferences(context)
                        prefs.saveServers(servers)
                        Log.i(TAG, "Successfully updated subscription. Loaded ${servers.size} servers.")
                        true
                    } else {
                        Log.e(TAG, "Subscription content parsed, but no valid servers found.")
                        false
                    }
                } else {
                    Log.e(TAG, "Failed to fetch subscription. HTTP code: ${connection.responseCode}")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching subscription", e)
                false
            }
        }
    }
}
