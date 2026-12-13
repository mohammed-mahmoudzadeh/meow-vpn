package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {
    private const val SOCKS_PORT = 10808

    fun build(server: ServerConfig): String {
        val root = JSONObject()

        // Log Settings
        val log = JSONObject()
        log.put("loglevel", "warning")
        root.put("log", log)

        // Inbounds (SOCKS)
        val inbounds = JSONArray()
        val inbound = JSONObject()
        inbound.put("tag", "socks-in")
        inbound.put("listen", "127.0.0.1")
        inbound.put("port", SOCKS_PORT)
        inbound.put("protocol", "socks")
        val inboundSettings = JSONObject()
        inboundSettings.put("udp", true)
        inbound.put("settings", inboundSettings)
        inbounds.put(inbound)
        root.put("inbounds", inbounds)

        // Outbounds (VLESS)
        val outbounds = JSONArray()
        val outbound = JSONObject()
        outbound.put("tag", "proxy")
        outbound.put("protocol", "vless")

        // Settings -> Vnext
        val settings = JSONObject()
        val vnextArray = JSONArray()
        val vnext = JSONObject()
        vnext.put("address", server.address)
        vnext.put("port", server.port)

        val usersArray = JSONArray()
        val user = JSONObject()
        user.put("id", server.uuid)
        user.put("encryption", "none")
        if (!server.flow.isNullOrEmpty()) {
            user.put("flow", server.flow)
        }
        usersArray.put(user)
        vnext.put("users", usersArray)

        vnextArray.put(vnext)
        settings.put("vnext", vnextArray)
        outbound.put("settings", settings)

        // Stream Settings (Reality, TLS, etc.)
        val streamSettings = JSONObject()
        streamSettings.put("network", server.network)
        if (server.security != null) {
            streamSettings.put("security", server.security)
        }

        if (server.security == "reality") {
            val realitySettings = JSONObject()
            realitySettings.put("serverName", server.sni ?: "")
            realitySettings.put("fingerprint", server.fingerprint ?: "chrome")
            realitySettings.put("publicKey", server.publicKey ?: "")
            realitySettings.put("shortId", server.shortId ?: "")
            realitySettings.put("spiderX", "/")
            streamSettings.put("realitySettings", realitySettings)
        } else if (server.security == "tls") {
            val tlsSettings = JSONObject()
            tlsSettings.put("serverName", server.sni ?: "")
            if (!server.fingerprint.isNullOrEmpty()) {
                tlsSettings.put("fingerprint", server.fingerprint)
            }
            streamSettings.put("tlsSettings", tlsSettings)
        }

        outbound.put("streamSettings", streamSettings)
        outbounds.put(outbound)
        root.put("outbounds", outbounds)

        return root.toString()
    }
}
