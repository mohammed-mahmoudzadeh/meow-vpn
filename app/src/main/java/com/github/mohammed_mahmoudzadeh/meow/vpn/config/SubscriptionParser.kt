package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import android.util.Base64
import android.util.Log

object SubscriptionParser {
    private const val TAG = "SubscriptionParser"

    fun parseSubscriptionContent(content: String): List<ServerConfig> {
        // Many providers return the whole list Base64-encoded instead of plain links.
        val text = if (content.contains("://")) content else decodeBase64(content) ?: content

        val servers = mutableListOf<ServerConfig>()
        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                val config = ShareLinkParser.parse(trimmed)
                if (config != null) servers.add(config)
            }
        }
        Log.i(TAG, "Parsed ${servers.size} configs from subscription")
        return servers
    }

    private fun decodeBase64(raw: String): String? {
        val cleaned = raw.trim()
        for (flags in intArrayOf(Base64.DEFAULT, Base64.URL_SAFE)) {
            try {
                return String(Base64.decode(cleaned, flags), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                // try the next alphabet
            }
        }
        return null
    }
}
