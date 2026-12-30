package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.Blocklist
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.IranRouting
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.TunnelDns
import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {
    const val SOCKS_PORT = 10808
    const val PROBE_PORT = 10820
    val PROBE_PORTS = PROBE_PORT until PROBE_PORT + 100

    /** The first server carries all traffic; MeowVpnService decides which one that is. */
    private const val ACTIVE_TAG = "proxy-0"


    fun build(server: ServerConfig): String {
        val root = JSONObject()

        val log = JSONObject()
        log.put("loglevel", "warning")
        root.put("log", log)

        val inbounds = JSONArray()
        val inbound = JSONObject()
        inbound.put("tag", "socks-in")
        inbound.put("listen", "127.0.0.1")
        inbound.put("port", SOCKS_PORT)
        inbound.put("protocol", "socks")
        val inboundSettings = JSONObject()
        inboundSettings.put("udp", true)
        requireLocalAuth(inboundSettings)
        inbound.put("settings", inboundSettings)
        inbounds.put(inbound)
        root.put("inbounds", inbounds)

        val outbounds = JSONArray()
        outbounds.put(buildOutbound(server, "proxy"))

        val blackhole = JSONObject()
        blackhole.put("tag", "block")
        blackhole.put("protocol", "blackhole")
        outbounds.put(blackhole)

        root.put("outbounds", outbounds)

        return root.toString()
    }

    private fun requireLocalAuth(settings: JSONObject): JSONObject = settings
        .put("auth", "password")
        .put(
            "accounts",
            JSONArray().put(
                JSONObject().put("user", LocalProxyAuth.username).put("pass", LocalProxyAuth.password)
            )
        )

    private fun buildOutbound(server: ServerConfig, tag: String): JSONObject {
        // Flat form: newer cores removed the nested "vnext" / "servers" lists.
        val settings = JSONObject()
            .put("address", server.address)
            .put("port", server.port)
        if (server.protocol == "trojan") {
            settings.put("password", server.uuid)
        } else {
            settings.put("id", server.uuid).put("encryption", "none")
            if (!server.flow.isNullOrEmpty() && server.network == "tcp") settings.put("flow", server.flow)
        }

        val mux = JSONObject()
            .put("enabled", true)
            .put("concurrency", -1)
            .put("xudpConcurrency", 16)
            .put("xudpProxyUDP443", "skip")

        return JSONObject()
            .put("tag", tag)
            .put("protocol", server.protocol)
            .put("settings", settings)
            .put("streamSettings", buildStreamSettings(server))
            .put("mux", mux)
    }

    /** Transport + security part of an outbound (tcp / ws / grpc / httpupgrade / xhttp, reality / tls). */
    private fun buildStreamSettings(server: ServerConfig): JSONObject {
        val stream = JSONObject()
        stream.put("network", server.network)

        val security = server.security
        if (!security.isNullOrEmpty()) stream.put("security", security)

        when (security) {
            "reality" -> {
                val reality = JSONObject()
                reality.put("serverName", server.sni ?: "")
                reality.put("fingerprint", server.fingerprint ?: "chrome")
                reality.put("publicKey", server.publicKey ?: "")
                reality.put("shortId", server.shortId ?: "")
                reality.put("spiderX", server.spiderX ?: "/")
                stream.put("realitySettings", reality)
            }
            "tls" -> {
                val tls = JSONObject()
                tls.put("serverName", server.sni ?: server.host ?: server.address)
                tls.put("fingerprint", server.fingerprint ?: "chrome")
                val alpn = server.alpn?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                if (alpn.isNotEmpty()) {
                    val array = JSONArray()
                    alpn.forEach { array.put(it) }
                    tls.put("alpn", array)
                }
                stream.put("tlsSettings", tls)
            }
        }

        when (server.network) {
            "ws" -> {
                val ws = JSONObject()
                ws.put("path", server.path ?: "/")
                val host = server.host ?: server.sni
                if (!host.isNullOrEmpty()) {
                    ws.put("host", host)
                    ws.put("headers", JSONObject().put("Host", host))
                }
                stream.put("wsSettings", ws)
            }
            "grpc" -> {
                val grpc = JSONObject()
                grpc.put("serviceName", server.serviceName ?: server.path ?: "")
                grpc.put("multiMode", server.mode == "multi")
                val authority = server.host ?: server.sni
                if (!authority.isNullOrEmpty()) grpc.put("authority", authority)
                stream.put("grpcSettings", grpc)
            }
            "httpupgrade" -> {
                val upgrade = JSONObject()
                upgrade.put("path", server.path ?: "/")
                val host = server.host ?: server.sni
                if (!host.isNullOrEmpty()) upgrade.put("host", host)
                stream.put("httpupgradeSettings", upgrade)
            }
            "xhttp" -> {
                val xhttp = JSONObject()
                xhttp.put("path", server.path ?: "/")
                val host = server.host ?: server.sni
                if (!host.isNullOrEmpty()) xhttp.put("host", host)
                xhttp.put("mode", server.mode ?: "auto")
                stream.put("xhttpSettings", xhttp)
            }
        }
        return stream
    }

    fun buildWithBalancer(
        servers: List<ServerConfig>,
        lanShareEnabled: Boolean,
        lanSharePassword: String?,
        lanShareRequireAuth: Boolean = true,
        geoDir: String? = null,
        lanSubnets: List<String> = emptyList(),
        ownAddresses: List<String> = emptyList()
    ): String {
        val root = JSONObject()
        if (geoDir != null) {
            root.put("env", JSONObject().put("XRAY_LOCATION_ASSET", geoDir))
        }

        root.put("dns", TunnelDns.config())

        val log = JSONObject()
        log.put("loglevel", "warning")
        root.put("log", log)

        val inbounds = JSONArray()
        val inbound = JSONObject()
        inbound.put("tag", "socks-in")
        inbound.put("listen", "127.0.0.1")
        inbound.put("port", SOCKS_PORT)
        inbound.put("protocol", "socks")
        val inboundSettings = JSONObject()
        inboundSettings.put("udp", true)
        requireLocalAuth(inboundSettings)
        inbound.put("settings", inboundSettings)
        if (geoDir != null) inbound.put("sniffing", IranRouting.sniffing())
        inbounds.put(inbound)

        // LAN Share inbound (SOCKS5 on port 1080). Password auth is optional; without a password
        // the routing rules below still restrict it to clients on the same local subnet.
        val lanShareInboundEnabled = lanShareEnabled && (!lanShareRequireAuth || !lanSharePassword.isNullOrEmpty())
        if (lanShareInboundEnabled) {
            val lanInbound = JSONObject()
            lanInbound.put("tag", "socks-lan")
            lanInbound.put("listen", "0.0.0.0")
            lanInbound.put("port", LanShareManager.PORT)
            lanInbound.put("protocol", "socks")
            val lanSettings = JSONObject()
            lanSettings.put("udp", true)
            if (lanShareRequireAuth) {
                lanSettings.put("auth", "password")
                val accountsArray = JSONArray()
                val account = JSONObject()
                account.put("user", LanShareManager.USERNAME)
                account.put("pass", lanSharePassword)
                accountsArray.put(account)
                lanSettings.put("accounts", accountsArray)
            } else {
                lanSettings.put("auth", "noauth")
            }
            lanInbound.put("settings", lanSettings)
            if (geoDir != null) lanInbound.put("sniffing", IranRouting.sniffing())
            inbounds.put(lanInbound)
        }

        root.put("inbounds", inbounds)

        val outbounds = JSONArray()
        val serverTags = mutableListOf<String>()

        for ((index, server) in servers.withIndex()) {
            val tag = "proxy-$index"
            serverTags.add(tag)
            outbounds.put(buildOutbound(server, tag))
        }

        val blackhole = JSONObject()
        blackhole.put("tag", "block")
        blackhole.put("protocol", "blackhole")
        outbounds.put(blackhole)
        // Added after the proxies: the first outbound is Xray's default and must stay a proxy.
        if (geoDir != null) outbounds.put(IranRouting.directOutbound())
        outbounds.put(TunnelDns.outbound())
        root.put("outbounds", outbounds)

        val routing = JSONObject()
        val rules = JSONArray()
        // Each loaded server has its own loopback port, so standbys can be tested while connected.
        for (index in servers.indices) {
            inbounds.put(
                JSONObject().put("tag", "probe-$index").put("listen", "127.0.0.1")
                    .put("port", PROBE_PORT + index).put("protocol", "socks")
                    .put("settings", requireLocalAuth(JSONObject()))
            )
            rules.put(
                JSONObject().put("inboundTag", JSONArray().put("probe-$index"))
                    .put("outboundTag", serverTags[index])
            )
        }
        // Blocked sites come before every rule that would let them through.
        if (geoDir != null) Blocklist.rule(geoDir, "block")?.let { rules.put(it) }
        // DNS first, so port 53 never matches a direct rule below.
        rules.put(TunnelDns.upstreamRule(ACTIVE_TAG))
        rules.put(TunnelDns.interceptRule("socks-in"))
        if (geoDir != null) {
            IranRouting.directRules("socks-in", allowPrivate = true).forEach { rules.put(it) }
        }
        // Catch-all: whatever was not matched above goes through the proxy.
        val rule = JSONObject()
        rule.put("inboundTag", JSONArray().put("socks-in"))
        rule.put("outboundTag", ACTIVE_TAG)
        rules.put(rule)

        if (lanShareInboundEnabled) {
            // Apps on this phone must not use this inbound to get around the loopback password.
            if (ownAddresses.isNotEmpty()) {
                rules.put(
                    JSONObject().put("inboundTag", JSONArray().put("socks-lan"))
                        .put("source", JSONArray(ownAddresses + listOf("127.0.0.0/8", "::1/128")))
                        .put("outboundTag", "block")
                )
            }
            // Only clients on the same subnet may use the shared proxy, through the same server as the phone.
            val lanAllowRule = JSONObject()
            lanAllowRule.put("inboundTag", JSONArray().put("socks-lan"))
            // An empty source list would match everyone, so fall back to an address nobody has.
            val lanSources = JSONArray(lanSubnets.ifEmpty { listOf("192.0.2.1/32") })
            lanAllowRule.put("source", lanSources)
            lanAllowRule.put("outboundTag", ACTIVE_TAG)
            rules.put(TunnelDns.interceptRule("socks-lan").put("source", lanSources))
            if (geoDir != null) {
                IranRouting.directRules("socks-lan", allowPrivate = false)
                    .forEach { rules.put(it.put("source", lanSources)) }
            }
            rules.put(lanAllowRule)

            // Anything else that reaches the LAN inbound (e.g. from the internet) is dropped.
            val lanBlockRule = JSONObject()
            lanBlockRule.put("inboundTag", JSONArray().put("socks-lan"))
            lanBlockRule.put("outboundTag", "block")
            rules.put(lanBlockRule)
        }
        // AsIs: never resolve domains just to route them (that would leak DNS queries).
        routing.put("domainStrategy", "AsIs")
        routing.put("rules", rules)

        root.put("routing", routing)

        return root.toString()
    }
}