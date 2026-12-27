package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import android.net.Uri
import android.util.Log

object ShareLinkParser {
    private const val TAG = "ShareLinkParser"

    fun parse(link: String): ServerConfig? {
        val trimmedLink = link.trim()
        return if (trimmedLink.startsWith("vless://", ignoreCase = true)) {
            parseLink(trimmedLink, "vless")
        } else if (trimmedLink.startsWith("trojan://", ignoreCase = true)) {
            parseLink(trimmedLink, "trojan")
        } else {
            Log.w(TAG, "Unsupported protocol")
            null
        }
    }

    private val SUPPORTED_NETWORKS = setOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")
    private val SUPPORTED_SECURITY = setOf("reality", "tls")

    private fun parseLink(link: String, protocol: String): ServerConfig? {
        try {
            val uri = Uri.parse(link)
            // VLESS: the user id. Trojan: the password.
            val uuid = uri.userInfo?.takeIf { it.isNotEmpty() } ?: return null
            val address = uri.host?.trim('[', ']') ?: return null
            val port = if (uri.port != -1) uri.port else 443
            val remark = if (uri.fragment != null) Uri.decode(uri.fragment) else "Unnamed"

            // Reject what the config builder cannot express, instead of producing a server that
            // looks fine but never connects.
            val encryption = uri.getQueryParameter("encryption")
            if (protocol == "vless" && !encryption.isNullOrEmpty() && encryption != "none") {
                Log.w(TAG, "Skipping '$remark': VLESS encryption '$encryption' is not supported")
                return null
            }

            var network = (uri.getQueryParameter("type") ?: "tcp").lowercase()
            if (network == "splithttp") network = "xhttp"
            if (network == "raw") network = "tcp"
            if (network !in SUPPORTED_NETWORKS) {
                Log.w(TAG, "Skipping '$remark': transport '$network' is not supported")
                return null
            }
            if (network == "tcp" && uri.getQueryParameter("headerType") == "http") {
                Log.w(TAG, "Skipping '$remark': TCP HTTP header obfuscation is not supported")
                return null
            }

            // Trojan links usually omit this because TLS is the protocol's default.
            val defaultSecurity = if (protocol == "trojan") "tls" else null
            val security = (uri.getQueryParameter("security")?.lowercase() ?: defaultSecurity)
                ?.takeIf { it.isNotEmpty() && it != "none" }
            if (security != null && security !in SUPPORTED_SECURITY) {
                Log.w(TAG, "Skipping '$remark': security '$security' is not supported")
                return null
            }

            return ServerConfig(
                remark = remark,
                protocol = protocol,
                address = address,
                port = port,
                uuid = uuid,
                flow = uri.getQueryParameter("flow"),
                security = security,
                sni = uri.getQueryParameter("sni"),
                fingerprint = uri.getQueryParameter("fp"),
                publicKey = uri.getQueryParameter("pbk"),
                shortId = uri.getQueryParameter("sid"),
                network = network,
                path = uri.getQueryParameter("path"),
                host = uri.getQueryParameter("host"),
                mode = uri.getQueryParameter("mode"),
                alpn = uri.getQueryParameter("alpn"),
                serviceName = uri.getQueryParameter("serviceName"),
                spiderX = uri.getQueryParameter("spx")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse $protocol link", e)
            return null
        }
    }
}
