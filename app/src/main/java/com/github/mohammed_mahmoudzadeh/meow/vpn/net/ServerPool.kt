package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * What we know about the servers loaded into Xray. The first one carries the traffic, the others
 * are hot standbys that are probed while connected, so switching needs no scan.
 */
class ServerPool(private val clock: () -> Long = System::currentTimeMillis) {

    companion object {
        const val SIZE = 6
        private const val FRESH_MS = 3 * 60_000L
        private const val COOLDOWN_MS = 10 * 60_000L
    }

    private class Result(val latency: Long?, val at: Long)

    private val results = ConcurrentHashMap<String, Result>()
    private val cooling = ConcurrentHashMap<String, Long>()

    /** [latency] null means the server did not answer. */
    fun record(server: ServerConfig, latency: Long?) {
        results[server.id] = Result(latency, clock())
    }

    /** Keeps a server that failed, or that the user switched away from, out for a while. */
    fun penalize(server: ServerConfig) {
        cooling[server.address] = clock() + COOLDOWN_MS
    }

    /** Old measurements say nothing about a new network. */
    fun clear() {
        results.clear()
        cooling.clear()
    }

    private fun isCooling(server: ServerConfig) = (cooling[server.address] ?: 0L) > clock()

    private fun latency(server: ServerConfig): Long? =
        results[server.id]?.takeIf { clock() - it.at < FRESH_MS }?.latency

    private fun isDead(server: ServerConfig) =
        results[server.id]?.let { it.latency == null && clock() - it.at < FRESH_MS } == true

    /** Recently answering servers on another host than [exclude], fastest first. */
    fun ready(servers: List<ServerConfig>, exclude: String?): List<ServerConfig> = servers
        .filter { it.address != exclude && !isCooling(it) && latency(it) != null }
        .sortedBy { latency(it) }

    /** The next set to load: [active], then ready standbys, then candidates not known to be dead. */
    fun members(active: ServerConfig, candidates: List<ServerConfig>): List<ServerConfig> {
        val untested = candidates.filter { !isCooling(it) && !isDead(it) }
        // One per host, so that switching really changes the server.
        return (listOf(active) + ready(candidates, active.address) + untested)
            .distinctBy { it.address }
            .take(SIZE)
    }
}
