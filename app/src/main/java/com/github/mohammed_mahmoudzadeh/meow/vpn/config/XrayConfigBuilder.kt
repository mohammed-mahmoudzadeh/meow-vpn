package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.IranRouting
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.TunnelDns
import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {
    const val SOCKS_PORT = 10808
    private const val ACTIVE_NODES = 1

    // Ranking probes only; the service watchdog handles outages. Each node is probed about once per
    // interval and judged on the last SAMPLING results (a window of interval x sampling).
    private const val OBSERVATORY_INTERVAL = "60s"
    private const val OBSERVATORY_SAMPLING = 4
    private const val LAN_SHARE_PORT = LanShareManager.PORT

    private val LAN_SOURCES = listOf(
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "127.0.0.0/8",
        "fc00::/7",
        "fe80::/10",
        "::1/128"
    )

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
        inbound.put("settings", inboundSettings)
        inbounds.put(inbound)
        root.put("inbounds", inbounds)

        val outbounds = JSONArray()
        val outbound = JSONObject()
        outbound.put("tag", "proxy")
        outbound.put("protocol", "vless")

        val settings = JSONObject()
        val vnextArray = JSONArray()
        val vnext = JSONObject()
        vnext.put("address", server.address)
        vnext.put("port", server.port)

        val usersArray = JSONArray()
        val user = JSONObject()
        user.put("id", server.uuid)
        user.put("encryption", "none")
        if (!server.flow.isNullOrEmpty() && server.network == "tcp") user.put("flow", server.flow)
        usersArray.put(user)
        vnext.put("users", usersArray)
        vnextArray.put(vnext)
        settings.put("vnext", vnextArray)
        outbound.put("settings", settings)

        outbound.put("streamSettings", buildStreamSettings(server))

        val mux = JSONObject()
        mux.put("enabled", true)
        mux.put("concurrency", -1)
        mux.put("xudpConcurrency", 16)
        mux.put("xudpProxyUDP443", "skip")
        outbound.put("mux", mux)

        outbounds.put(outbound)

        val blackhole = JSONObject()
        blackhole.put("tag", "block")
        blackhole.put("protocol", "blackhole")
        outbounds.put(blackhole)

        root.put("outbounds", outbounds)

        return root.toString()
    }

    /** Transport + security part of a VLESS outbound (tcp / ws / grpc / httpupgrade / xhttp, reality / tls). */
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
        geoDir: String? = null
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
        inbound.put("settings", inboundSettings)
        if (geoDir != null) inbound.put("sniffing", IranRouting.sniffing())
        inbounds.put(inbound)

        // LAN Share inbound (SOCKS5 on port 1080). Password auth is optional; without a password
        // the routing rules below still restrict it to clients on private (LAN) addresses.
        val lanShareInboundEnabled = lanShareEnabled && (!lanShareRequireAuth || !lanSharePassword.isNullOrEmpty())
        if (lanShareInboundEnabled) {
            val lanInbound = JSONObject()
            lanInbound.put("tag", "socks-lan")
            lanInbound.put("listen", "0.0.0.0")
            lanInbound.put("port", LAN_SHARE_PORT)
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
            val outbound = JSONObject()
            val tag = "proxy-$index"
            serverTags.add(tag)
            outbound.put("tag", tag)
            outbound.put("protocol", "vless")

            val settings = JSONObject()
            val vnextArray = JSONArray()
            val vnext = JSONObject()
            vnext.put("address", server.address)
            vnext.put("port", server.port)

            val usersArray = JSONArray()
            val user = JSONObject()
            user.put("id", server.uuid)
            user.put("encryption", "none")
            if (!server.flow.isNullOrEmpty() && server.network == "tcp") user.put("flow", server.flow)
            usersArray.put(user)
            vnext.put("users", usersArray)
            vnextArray.put(vnext)
            settings.put("vnext", vnextArray)
            outbound.put("settings", settings)

            outbound.put("streamSettings", buildStreamSettings(server))

            val mux = JSONObject()
            mux.put("enabled", true)
            mux.put("concurrency", -1)
            mux.put("xudpConcurrency", 16)
            mux.put("xudpProxyUDP443", "skip")
            outbound.put("mux", mux)

            outbounds.put(outbound)
        }

        val blackhole = JSONObject()
        blackhole.put("tag", "block")
        blackhole.put("protocol", "blackhole")
        outbounds.put(blackhole)
        // Added after the proxies: the first outbound is Xray's default and must stay a proxy.
        if (geoDir != null) outbounds.put(IranRouting.directOutbound())
        outbounds.put(TunnelDns.outbound())
        root.put("outbounds", outbounds)

        val burstObservatory = JSONObject()
        val pingConfig = JSONObject()
        // Plain HTTP: the tunnel is already encrypted and this avoids a second TLS handshake per probe.
        pingConfig.put("destination", "http://www.gstatic.com/generate_204")
        // Every probe is a full TLS connection through each server, so this is the biggest source
        // of idle data and radio wake-ups. 60s keeps failover reasonably quick at 1/6 of the cost.
        pingConfig.put("interval", OBSERVATORY_INTERVAL)
        pingConfig.put("sampling", OBSERVATORY_SAMPLING)
        pingConfig.put("timeout", "5s")
        burstObservatory.put("pingConfig", pingConfig)

        val subjectSelectorArray = JSONArray()
        for (tag in serverTags) subjectSelectorArray.put(tag)
        burstObservatory.put("subjectSelector", subjectSelectorArray)
        root.put("burstObservatory", burstObservatory)

        val routing = JSONObject()
        val rules = JSONArray()
        // DNS first, so port 53 never matches a direct rule below.
        rules.put(TunnelDns.upstreamRule("balancer"))
        rules.put(TunnelDns.interceptRule("socks-in"))
        if (geoDir != null) {
            IranRouting.directRules("socks-in", allowPrivate = true).forEach { rules.put(it) }
        }
        // Catch-all: whatever was not matched above goes through the proxy.
        val rule = JSONObject()
        rule.put("inboundTag", JSONArray().put("socks-in"))
        rule.put("balancerTag", "balancer")
        rules.put(rule)

        if (lanShareInboundEnabled) {
            // Only clients on private/LAN addresses may use the shared proxy, through the balancer.
            val lanAllowRule = JSONObject()
            lanAllowRule.put("inboundTag", JSONArray().put("socks-lan"))
            val lanSources = JSONArray()
            for (cidr in LAN_SOURCES) lanSources.put(cidr)
            lanAllowRule.put("source", lanSources)
            lanAllowRule.put("balancerTag", "balancer")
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

        val balancers = JSONArray()
        val balancer = JSONObject()
        balancer.put("tag", "balancer")

        val balancerSelectorArray = JSONArray()
        for (tag in serverTags) balancerSelectorArray.put(tag)
        balancer.put("selector", balancerSelectorArray)
        // Until the observatory has results, use the best (first) server instead of dropping traffic.
        serverTags.firstOrNull()?.let { balancer.put("fallbackTag", it) }

        val strategy = JSONObject()
        strategy.put("type", "leastLoad")
        val strategySettings = JSONObject()
        // Always use the single best node (lowest RTT with jitter penalty) instead of spreading
        // connections randomly: stable exit IP, no QUIC/UDP split across servers, no slow nodes
        // picked by chance. A node that failed a recent probe is skipped until it recovers.
        // Raise ACTIVE_NODES to spread load over the N best nodes instead.
        strategySettings.put("expected", ACTIVE_NODES)
        strategySettings.put("maxRTT", "3000ms")
        strategySettings.put("tolerance", 0.1)

        strategy.put("settings", strategySettings)
        balancer.put("strategy", strategy)
        balancers.put(balancer)

        routing.put("balancers", balancers)
        root.put("routing", routing)

        return root.toString()
    }
}