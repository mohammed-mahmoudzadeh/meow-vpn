package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {
    const val SOCKS_PORT = 10808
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
        if (!server.flow.isNullOrEmpty()) user.put("flow", server.flow)
        usersArray.put(user)
        vnext.put("users", usersArray)
        vnextArray.put(vnext)
        settings.put("vnext", vnextArray)
        outbound.put("settings", settings)

        val streamSettings = JSONObject()
        streamSettings.put("network", server.network)
        if (server.security != null) streamSettings.put("security", server.security)
        if (server.security == "reality") {
            val realitySettings = JSONObject()
            realitySettings.put("serverName", server.sni ?: "")
            realitySettings.put("fingerprint", server.fingerprint ?: "chrome")
            realitySettings.put("publicKey", server.publicKey ?: "")
            realitySettings.put("shortId", server.shortId ?: "")
            realitySettings.put("spiderX", "/")
            streamSettings.put("realitySettings", realitySettings)
        }
        outbound.put("streamSettings", streamSettings)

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

    fun buildWithBalancer(
        servers: List<ServerConfig>,
        lanShareEnabled: Boolean,
        lanSharePassword: String?,
        lanShareRequireAuth: Boolean = true
    ): String {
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
            if (!server.flow.isNullOrEmpty()) user.put("flow", server.flow)
            usersArray.put(user)
            vnext.put("users", usersArray)
            vnextArray.put(vnext)
            settings.put("vnext", vnextArray)
            outbound.put("settings", settings)

            val streamSettings = JSONObject()
            streamSettings.put("network", server.network)
            if (server.security != null) streamSettings.put("security", server.security)
            if (server.security == "reality") {
                val realitySettings = JSONObject()
                realitySettings.put("serverName", server.sni ?: "")
                realitySettings.put("fingerprint", server.fingerprint ?: "chrome")
                realitySettings.put("publicKey", server.publicKey ?: "")
                realitySettings.put("shortId", server.shortId ?: "")
                realitySettings.put("spiderX", "/")
                streamSettings.put("realitySettings", realitySettings)
            }
            outbound.put("streamSettings", streamSettings)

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
        root.put("outbounds", outbounds)

        val burstObservatory = JSONObject()
        val pingConfig = JSONObject()
        pingConfig.put("destination", "https://www.gstatic.com/generate_204")
        pingConfig.put("interval", "10s")
        pingConfig.put("sampling", 2)
        pingConfig.put("timeout", "5s")
        burstObservatory.put("pingConfig", pingConfig)

        val subjectSelectorArray = JSONArray()
        for (tag in serverTags) subjectSelectorArray.put(tag)
        burstObservatory.put("subjectSelector", subjectSelectorArray)
        root.put("burstObservatory", burstObservatory)

        val routing = JSONObject()
        val rules = JSONArray()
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
            rules.put(lanAllowRule)

            // Anything else that reaches the LAN inbound (e.g. from the internet) is dropped.
            val lanBlockRule = JSONObject()
            lanBlockRule.put("inboundTag", JSONArray().put("socks-lan"))
            lanBlockRule.put("outboundTag", "block")
            rules.put(lanBlockRule)
        }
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
        strategySettings.put("expected", 1)
        strategySettings.put("maxRTT", "2000ms")
        strategySettings.put("tolerance", 0.1)

        val baselines = JSONArray()
        baselines.put("800ms")
        baselines.put("1500ms")
        baselines.put("2000ms")
        strategySettings.put("baselines", baselines)

        strategy.put("settings", strategySettings)
        balancer.put("strategy", strategy)
        balancers.put(balancer)

        routing.put("balancers", balancers)
        root.put("routing", routing)

        return root.toString()
    }
}