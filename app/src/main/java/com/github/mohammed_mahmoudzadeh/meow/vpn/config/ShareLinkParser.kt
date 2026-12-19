package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import android.net.Uri
import android.util.Log

object ShareLinkParser {
    private const val TAG = "ShareLinkParser"

    fun parse(link: String): ServerConfig? {
        val trimmedLink = link.trim()
        return if (trimmedLink.startsWith("vless://", ignoreCase = true)) {
            parseVless(trimmedLink)
        } else {
            Log.w(TAG, "Unsupported protocol")
            null
        }
    }

    private fun parseVless(link: String): ServerConfig? {
        try {
            val uri = Uri.parse(link)
            val uuid = uri.userInfo ?: return null
            val address = uri.host?.trim('[', ']') ?: return null
            val port = if (uri.port != -1) uri.port else 443
            val remark = if (uri.fragment != null) Uri.decode(uri.fragment) else "Unnamed"

            return ServerConfig(
                remark = remark,
                protocol = "vless",
                address = address,
                port = port,
                uuid = uuid,
                flow = uri.getQueryParameter("flow"),
                security = uri.getQueryParameter("security"),
                sni = uri.getQueryParameter("sni"),
                fingerprint = uri.getQueryParameter("fp"),
                publicKey = uri.getQueryParameter("pbk"),
                shortId = uri.getQueryParameter("sid"),
                network = uri.getQueryParameter("type") ?: "tcp",
                path = uri.getQueryParameter("path"),
                host = uri.getQueryParameter("host"),
                mode = uri.getQueryParameter("mode")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse VLESS link", e)
            return null
        }
    }
}
