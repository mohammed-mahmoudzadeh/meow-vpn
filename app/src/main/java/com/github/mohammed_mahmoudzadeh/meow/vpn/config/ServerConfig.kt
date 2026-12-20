package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import java.util.UUID

data class ServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val remark: String,
    val protocol: String,
    val address: String,
    val port: Int,
    val uuid: String,
    val flow: String? = null,
    val security: String? = null,
    val sni: String? = null,
    val fingerprint: String? = null,
    val publicKey: String? = null,
    val shortId: String? = null,
    val network: String = "tcp",
    val path: String? = null,
    val host: String? = null,
    val mode: String? = null,
    val alpn: String? = null,
    val serviceName: String? = null,
    val spiderX: String? = null
) {
    // Logs print servers a lot; never include the UUID, keys, short id, path or host.
    override fun toString(): String = "Server($network/${security ?: "none"} $address:$port)"
}