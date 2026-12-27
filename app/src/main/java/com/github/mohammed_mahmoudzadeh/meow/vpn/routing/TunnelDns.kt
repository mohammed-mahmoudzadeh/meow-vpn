package com.github.mohammed_mahmoudzadeh.meow.vpn.routing

import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in DNS. Every plain query on port 53 is answered by Xray, which asks its own upstreams
 * over TCP through the proxy. Nothing is ever sent to the local network's resolver.
 */
object TunnelDns {
    private const val UPSTREAM_TAG = "dns-upstream"
    private const val OUTBOUND_TAG = "dns-out"

    fun config(): JSONObject = JSONObject()
        .put("tag", UPSTREAM_TAG)
        // "tcp://" follows the routing rules; never use "tcp+local://" or "localhost" here.
        .put("servers", JSONArray(listOf("tcp://1.1.1.1", "tcp://8.8.8.8")))
        .put("queryStrategy", "UseIPv4")

    fun outbound(): JSONObject =
        JSONObject().put("tag", OUTBOUND_TAG).put("protocol", "dns")

    /** Hands an inbound's DNS queries to the built-in DNS. Must precede all direct rules. */
    fun interceptRule(inboundTag: String): JSONObject = JSONObject()
        .put("inboundTag", JSONArray().put(inboundTag))
        .put("port", "53")
        .put("outboundTag", OUTBOUND_TAG)

    /** Sends the built-in DNS's own upstream queries through the proxy. */
    fun upstreamRule(outboundTag: String): JSONObject = JSONObject()
        .put("inboundTag", JSONArray().put(UPSTREAM_TAG))
        .put("outboundTag", outboundTag)
}
