package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import android.util.Log

object SubscriptionParser {
    private const val TAG = "SubscriptionParser"

    fun parseSubscriptionContent(content: String): List<ServerConfig> {
        val servers = mutableListOf<ServerConfig>()
        for (line in content.lines()) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                val config = ShareLinkParser.parse(trimmed)
                if (config != null) servers.add(config)
            }
        }
        Log.i(TAG, "Parsed ${servers.size} configs from subscription")
        return servers
    }
}
