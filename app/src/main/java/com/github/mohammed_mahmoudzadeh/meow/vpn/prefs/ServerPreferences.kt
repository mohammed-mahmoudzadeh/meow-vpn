package com.github.mohammed_mahmoudzadeh.meow.vpn.prefs

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig

class ServerPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("meow_vpn_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val serversKey = "servers_list"
    private val topServersKey = "top_servers_list"
    private val selectedServerKey = "selected_server_id"
    private val subscriptionUrlKey = "subscription_url"
    private val lanShareEnabledKey = "lan_share_enabled"
    private val lanSharePasswordKey = "lan_share_password"
    private val lanShareAuthKey = "lan_share_auth_required"

    fun saveServers(servers: List<ServerConfig>) {
        prefs.edit().putString(serversKey, gson.toJson(servers)).apply()
    }

    fun loadServers(): List<ServerConfig> {
        val json = prefs.getString(serversKey, null) ?: return emptyList()
        val type = object : TypeToken<List<ServerConfig>>() {}.type
        return try { gson.fromJson(json, type) } catch (e: Exception) { emptyList() }
    }

    fun saveTopServers(servers: List<ServerConfig>) {
        prefs.edit().putString(topServersKey, gson.toJson(servers)).apply()
    }

    fun loadTopServers(): List<ServerConfig> {
        val json = prefs.getString(topServersKey, null) ?: return emptyList()
        val type = object : TypeToken<List<ServerConfig>>() {}.type
        return try { gson.fromJson(json, type) } catch (e: Exception) { emptyList() }
    }

    fun saveSelectedServer(id: String) {
        prefs.edit().putString(selectedServerKey, id).apply()
    }

    fun getSelectedServer(): ServerConfig? {
        val id = prefs.getString(selectedServerKey, null) ?: return null
        return loadServers().find { it.id == id }
    }

    fun saveSubscriptionUrl(url: String) {
        prefs.edit().putString(subscriptionUrlKey, url).apply()
    }

    fun getSubscriptionUrl(): String? {
        return prefs.getString(subscriptionUrlKey, null)
    }

    fun setLanShareEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(lanShareEnabledKey, enabled).apply()
    }

    fun isLanShareEnabled(): Boolean {
        return prefs.getBoolean(lanShareEnabledKey, false)
    }

    fun setLanShareAuthRequired(required: Boolean) {
        prefs.edit().putBoolean(lanShareAuthKey, required).apply()
    }

    fun isLanShareAuthRequired(): Boolean {
        return prefs.getBoolean(lanShareAuthKey, true)
    }

    fun setLanSharePassword(password: String) {
        prefs.edit().putString(lanSharePasswordKey, password).apply()
    }

    fun getLanSharePassword(): String? {
        return prefs.getString(lanSharePasswordKey, null)
    }
}