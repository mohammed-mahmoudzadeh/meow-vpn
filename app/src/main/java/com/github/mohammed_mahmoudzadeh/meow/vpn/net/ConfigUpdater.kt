package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.content.Context
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.DefaultConfigsCrypto
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.SubscriptionParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/**
 * Keeps the default server list up to date. The host is not trusted: a download is accepted only
 * if it was signed with our private key and is newer than the list we already have.
 */
object ConfigUpdater {
    private const val TAG = "ConfigUpdater"
    private const val MAX_BYTES = 1024 * 1024
    private const val URLS_ASSET = "update_urls.txt"
    private const val DEADLINE_MS = 12_000L
    private const val APPLIED_KEY = "applied_version_v2"
    private val VERSION = Regex("^# version: (\\d+)")

    private class Defaults(val version: Long, val servers: List<ServerConfig>)

    /** The list inside the APK: the last resort when a downloaded one stops working. */
    fun bundled(context: Context): List<ServerConfig> = readBundled(context)?.servers.orEmpty()

    /**
     * Makes the newest list on the device (downloaded or bundled) the active one, if it is not
     * already. A subscription chosen by the user takes precedence.
     */
    @Synchronized
    fun apply(context: Context) {
        val prefs = ServerPreferences(context)
        if (prefs.getSubscriptionUrl() != null) return
        val newest = newest(context) ?: return
        val state = context.getSharedPreferences("config_updater", Context.MODE_PRIVATE)
        if (state.getLong(APPLIED_KEY, -1L) == newest.version && prefs.loadServers().isNotEmpty()) return
        prefs.saveServers(newest.servers)
        prefs.saveTopServers(emptyList())
        state.edit().putLong(APPLIED_KEY, newest.version).apply()
        Log.i(TAG, "Using ${newest.servers.size} servers, version ${newest.version}")
    }

    /**
     * Tries each address in turn. Returns true if one of them delivered a list signed by us.
     * [throughProxy] must be true when going through Xray (the app itself bypasses the tunnel).
     */
    suspend fun update(context: Context, throughProxy: Boolean): Boolean = withContext(Dispatchers.IO) {
        val proxy = if (throughProxy) {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", XrayConfigBuilder.SOCKS_PORT))
        } else {
            Proxy.NO_PROXY
        }
        val deadline = System.currentTimeMillis() + DEADLINE_MS
        var reached = false
        for (url in urls(context)) {
            if (System.currentTimeMillis() > deadline) break
            try {
                val bytes = download(url, proxy)
                val downloaded = read(context) { bytes } ?: continue
                reached = true
                if (install(context, bytes, downloaded)) break
                // An older copy (e.g. a stale mirror): the next address may have a newer one.
            } catch (e: Exception) {
                Log.w(TAG, "Update from $url failed: ${e.message}")
            }
        }
        reached
    }

    private fun urls(context: Context): List<String> = try {
        context.assets.open(URLS_ASSET).bufferedReader().use { it.readLines() }
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { if ("://" in it) it else "https://$it" }
            .filter { it.startsWith("https://") }
    } catch (e: Exception) {
        Log.w(TAG, "No $URLS_ASSET in the APK; updates are off")
        emptyList()
    }

    @Synchronized
    private fun install(context: Context, bytes: ByteArray, downloaded: Defaults): Boolean {
        if (downloaded.version <= (newest(context)?.version ?: -1L)) return false
        val temp = File(context.filesDir, "defaults.tmp")
        temp.writeBytes(bytes)
        check(temp.renameTo(cacheFile(context))) { "Could not save the new list" }
        apply(context)
        return true
    }

    private fun newest(context: Context): Defaults? =
        listOfNotNull(read(context) { cacheFile(context).readBytes() }, readBundled(context))
            .maxByOrNull { it.version }

    private fun readBundled(context: Context): Defaults? = read(context) {
        context.assets.open(DefaultConfigsCrypto.ENCRYPTED_ASSET).use { it.readBytes() }
    }

    private fun cacheFile(context: Context) = File(context.filesDir, DefaultConfigsCrypto.ENCRYPTED_ASSET)

    private fun read(context: Context, source: () -> ByteArray): Defaults? = try {
        val key = context.assets.open(DefaultConfigsCrypto.PUBLIC_KEY_ASSET)
            .bufferedReader().use { it.readText() }
        val text = String(DefaultConfigsCrypto.decrypt(source(), key), Charsets.UTF_8)
        val servers = SubscriptionParser.parseSubscriptionContent(text)
        val version = VERSION.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        if (servers.isEmpty()) null else Defaults(version, servers)
    } catch (e: Exception) {
        Log.d(TAG, "Ignoring unreadable list: ${e.message}")
        null
    }

    private fun download(url: String, proxy: Proxy): ByteArray {
        val connection = URL(url).openConnection(proxy) as HttpURLConnection
        try {
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.useCaches = false
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "HTTP ${connection.responseCode}" }
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            connection.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    check(out.size() <= MAX_BYTES) { "File too large" }
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }
}
