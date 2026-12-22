package com.github.mohammed_mahmoudzadeh.meow.vpn.routing

import org.json.JSONArray
import org.json.JSONObject

/**
 * Split tunnelling: Iranian destinations go direct. Anything not positively identified as
 * Iranian is left to the caller's catch-all rule, which sends it to the proxy.
 */
object IranRouting {
    const val DIRECT_TAG = "direct"

    // geosite:ir already covers *.ir; the second entry is the Persian top-level domain.
    private val DOMAINS = listOf("geosite:ir", "domain:xn--mgba3a4f16a")

    fun directOutbound(): JSONObject =
        JSONObject().put("tag", DIRECT_TAG).put("protocol", "freedom")

    /**
     * TUN traffic arrives as bare IP addresses, so the domain is read from TLS / HTTP / QUIC.
     * routeOnly: the domain only picks the route, the connection still goes to the original IP.
     */
    fun sniffing(): JSONObject = JSONObject()
        .put("enabled", true)
        .put("destOverride", JSONArray(listOf("http", "tls", "quic")))
        .put("routeOnly", true)

    /**
     * Direct rules for one inbound. [allowPrivate] also sends local-network addresses direct;
     * keep it off for shared (LAN) clients.
     */
    fun directRules(inboundTag: String, allowPrivate: Boolean): List<JSONObject> {
        fun rule(key: String, values: List<String>) = JSONObject()
            .put("inboundTag", JSONArray().put(inboundTag))
            .put(key, JSONArray(values))
            .put("outboundTag", DIRECT_TAG)

        val ips = if (allowPrivate) listOf("geoip:ir", "geoip:private") else listOf("geoip:ir")
        // Separate rules: conditions inside one rule must all match.
        return listOf(rule("domain", DOMAINS), rule("ip", ips))
    }
}
