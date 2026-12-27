package com.github.mohammed_mahmoudzadeh.meow.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.R
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.HevConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.SubscriptionParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.ConfigUpdater
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.XrayConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.ServerPool
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.HevTunnel
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.XrayEngine
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.BackgroundPingerWorker
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.ConnectionProbe
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.SubscriptionManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import com.github.mohammed_mahmoudzadeh.meow.vpn.routing.GeoAssets
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

class MeowVpnService : VpnService() {

    companion object {
        private const val TAG = "MeowVpnService"
        private const val UPDATE_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val UPDATE_RETRY_MS = 15 * 60 * 1000L
        private const val CHANNEL_ID = "meow_vpn_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.github.mohammed_mahmoudzadeh.meow.vpn.START"
        const val ACTION_STOP = "com.github.mohammed_mahmoudzadeh.meow.vpn.STOP"

        /** Re-applies the LAN sharing settings to a running VPN without disconnecting it. */
        const val ACTION_APPLY_LAN = "com.github.mohammed_mahmoudzadeh.meow.vpn.APPLY_LAN"

        const val ACTION_SWITCH = "com.github.mohammed_mahmoudzadeh.meow.vpn.SWITCH"

        private const val HEALTH_CHECK_INTERVAL_MS = 15_000L
        /** Standbys are probed on every Nth health check (once a minute). */
        private const val STANDBY_EVERY = 4
        private const val REFILL_INTERVAL_MS = 3 * 60_000L
        private const val PROBE_RETRY_DELAY_MS = 2_000L
        private const val NETWORK_SETTLE_MS = 2_000L
        private const val RECOVERY_BASE_DELAY_MS = 15_000L
        private const val MAX_RECOVERY_BACKOFF_MS = 120_000L
        private const val MAX_RECOVERY_CANDIDATES = 30

        /** Same machine listed twice (different path/uuid) would just halve the real redundancy. */
        private fun endpoint(server: ServerConfig) = "${server.address}:${server.port}"

        private const val TUN_MTU = 1500
        private const val TUN_IPV4 = "10.10.14.1"


        private val stateListeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

        private val mainHandler = Handler(Looper.getMainLooper())

        /** Listeners run on the main thread whenever the connection or LAN share state changes. */
        fun addStateListener(listener: () -> Unit) {
            stateListeners.add(listener)
        }

        fun removeStateListener(listener: () -> Unit) {
            stateListeners.remove(listener)
        }

        private fun notifyStateChanged() {
            mainHandler.post { stateListeners.forEach { it() } }
        }

        /** True while servers are being tested and the tunnel is being brought up. */
        @Volatile
        var isStarting: Boolean = false
            private set(value) {
                field = value
                notifyStateChanged()
            }

        /** Connected or connecting; background work must not touch the shared Xray core then. */
        val isBusy: Boolean
            get() = isRunning || isStarting

        @Volatile
        var isRunning: Boolean = false
            private set(value) {
                field = value
                notifyStateChanged()
            }

        /** True only if the running Xray instance was started with the LAN SOCKS inbound. */
        @Volatile
        var lanShareActive: Boolean = false
            private set(value) {
                field = value
                notifyStateChanged()
            }

        /** Whether the running LAN inbound requires the username/password. */
        @Volatile
        var lanShareAuthApplied: Boolean = true
            private set(value) {
                field = value
                notifyStateChanged()
            }
    }

    private var tunFd: ParcelFileDescriptor? = null
    private var hevConfigFile: File? = null
    private lateinit var prefs: ServerPreferences

    @Volatile
    private var startJob: Job? = null
    private var updateJob: Job? = null

    @Volatile
    private var lanApplyJob: Job? = null

    @Volatile
    private var watchdogJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Wakes the watchdog early, e.g. when the device switches between Wi-Fi and mobile data. */
    private val healthKick = Channel<Unit>(Channel.CONFLATED)

    /** The servers the running Xray instance was started with. */
    @Volatile
    private var activeServers: List<ServerConfig> = emptyList()

    private val pool = ServerPool()

    /** One switch (automatic or manual) at a time. */
    private val switchMutex = Mutex()

    @Volatile
    private var lastSwitch = 0L

    private val job = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + job)

    override fun onCreate() {
        super.onCreate()
        prefs = ServerPreferences(this)
        createNotificationChannel()
        scheduleBackgroundPinger()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_SWITCH -> {
                if (isRunning) serviceScope.launch { switchServer() } else stopSelf()
                return START_STICKY
            }
            ACTION_APPLY_LAN -> {
                if (isRunning) {
                    applyLanShare()
                } else if (startJob?.isActive != true) {
                    // Nothing to apply to; don't leave an idle service behind.
                    stopSelf()
                }
                return START_STICKY
            }
            else -> {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(if (isRunning) "Connected" else "Connecting...", 0)
                    )
                } catch (e: Exception) {
                    // e.g. ForegroundServiceStartNotAllowedException when the system restarts us
                    // from the background on Android 12+.
                    Log.e(TAG, "Could not start foreground service", e)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startVpn()
                return START_STICKY
            }
        }
    }

    private fun startVpn(attempt: Int = 0, fallback: List<ServerConfig>? = null) {
        if (isRunning || startJob?.isActive == true) {
            Log.w(TAG, "VPN is already running or starting")
            return
        }

        isStarting = true
        startJob = serviceScope.launch {
            try {
                updateNotification("Loading servers...", 0)
                if (attempt == 0) {
                    // Newest list first; if no address answers, carry on with what we have.
                    ConfigUpdater.update(this@MeowVpnService, throughProxy = false)
                    ConfigUpdater.apply(this@MeowVpnService)
                }
                var servers = fallback ?: prefs.loadServers()
                if (servers.isEmpty()) {
                    prefs.getSubscriptionUrl()?.let {
                        SubscriptionManager.updateSubscription(it, this@MeowVpnService)
                    }
                    servers = prefs.loadServers()
                }
                if (servers.isEmpty()) {
                    servers = ConfigUpdater.bundled(this@MeowVpnService)
                }
                if (servers.isEmpty()) {
                    updateNotification("No servers found!", 0)
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                    return@launch
                }

                var topServers = prefs.loadTopServers()
                
                if (topServers.isEmpty()) {
                    val totalServers = servers.size
                    val chunkSize = 10
                    val chunks = servers.chunked(chunkSize)
                    val aliveServers = mutableListOf<ServerConfig>()
                    var processedServers = 0

                    for (chunk in chunks) {
                        val results = XrayEngine.pingChunk(chunk, timeoutSeconds = 5)
                        Log.d(TAG, "Chunk results: ${results.size} total, ${results.count { it.second > 0 }} alive")
                        
                        val chunkAlive = results.filter { it.second > 0 }.map { it.first }
                        aliveServers.addAll(chunkAlive)
                        
                        processedServers += chunk.size
                        val progress = (processedServers.toFloat() / totalServers * 100).toInt().coerceIn(0, 100)
                        updateNotification("Testing servers...", progress)

                        if (aliveServers.size >= 5) {
                            Log.i(TAG, "Found 5 healthy servers. Stopping scan early.")
                            break
                        }
                    }

                    if (aliveServers.isEmpty()) {
                        Log.e(TAG, "No working servers found. All pings failed.")
                        if (retryStart(attempt)) return@launch
                        updateNotification("No working servers found.", 0)
                        withContext(Dispatchers.Main) { cleanupAfterFailure() }
                        return@launch
                    }

                    // Keep the servers that answered; the final check below orders them by fresh latency.
                    // (A 10 KB "speed test" per server used to run here: it only measured connection setup,
                    // was overridden by that ordering, and restarted the shared core five times.)
                    val top20 = aliveServers.distinctBy { endpoint(it) }.take(20)
                    prefs.saveTopServers(top20)
                    topServers = top20
                }

                // Final check: use pingChunk (real network test) instead of pingOnly
                val finalCheck = XrayEngine.pingChunk(topServers, timeoutSeconds = 5)
                val anyAlive = finalCheck.any { it.second > 0 }

                if (!anyAlive) {
                    Log.e(TAG, "All top servers are unreachable. Aborting VPN startup.")
                    if (retryStart(attempt)) return@launch
                    updateNotification("All servers unreachable. VPN not started.", 0)
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                    return@launch
                }

                // Put the servers that just answered first (fastest first). The first one is the
                // active server, so it must not be one that is currently down.
                val aliveNow = finalCheck.filter { it.second > 0 }.sortedBy { it.second }.map { it.first }
                    .distinctBy { endpoint(it) }
                topServers = aliveNow + topServers.filter { s -> aliveNow.none { it.id == s.id } }
                prefs.saveTopServers(topServers)
                pool.clear()
                finalCheck.forEach { pool.record(it.first, it.second.takeIf { ms -> ms > 0 }) }
                val balancerNodes = pool.members(aliveNow.first(), topServers)

                Log.i(TAG, "Starting Xray with the active server and its standbys...")
                XrayEngine.mutex.withLock {
                    try {
                        ensureActive()
                        XrayEngine.stop()

                        val lanShareEnabled = prefs.isLanShareEnabled()
                        val lanSharePassword = prefs.getLanSharePassword()
                        val lanShareAuth = prefs.isLanShareAuthRequired()
                        val started = XrayEngine.startWithBalancer(
                            balancerNodes, lanShareEnabled, lanSharePassword, lanShareAuth,
                            GeoAssets.install(this@MeowVpnService)
                        )
                        lanShareActive = started && lanShareEnabled && (!lanShareAuth || !lanSharePassword.isNullOrEmpty())
                        lanShareAuthApplied = lanShareAuth
                        if (started) {
                            activeServers = balancerNodes
                            Log.i(TAG, "Started with ${balancerNodes.size} server(s): $balancerNodes")
                        }

                        if (started) {
                            withContext(Dispatchers.Main) {
                                establishAndStart(balancerNodes.first())
                                if (isRunning) {
                                    updateNotification("Connected to ${balancerNodes.first().remark}", 0)
                                    startWatchdog()
                                }
                            }
                        } else {
                            Log.e(TAG, "Xray failed to start with top servers.")
                            withContext(Dispatchers.Main) { cleanupAfterFailure() }
                        }
                    } finally {
                        // Cancelled while Xray was starting: don't leave the core running.
                        if (!isRunning) XrayEngine.stop()
                    }
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error in startVpn", e)
                withContext(Dispatchers.Main) { cleanupAfterFailure() }
            } finally {
                // A cancelled start was already reset by stopVpn(); don't clobber a newer one.
                if (isActive && startJob === coroutineContext[Job]) isStarting = false
            }
        }
    }

    /**
     * Restarts only the Xray core with the current LAN sharing preferences. The TUN interface and
     * the tunnel stay up, so the user is not disconnected (connections blip for a moment).
     */
    private fun applyLanShare() {
        lanApplyJob?.cancel()
        // Waits for a switch or scan in progress: restarting the core under a scan would break it.
        lanApplyJob = serviceScope.launch { switchMutex.withLock { restartXray(activeServers) } }
    }

    /**
     * Restarts the Xray core with [servers] (and the current LAN sharing preferences) while the
     * tunnel stays up. Returns false if nothing was restarted or Xray could not be started.
     */
    private suspend fun restartXray(servers: List<ServerConfig>): Boolean = XrayEngine.mutex.withLock {
        if (!isRunning || servers.isEmpty()) return@withLock false

        val enabled = prefs.isLanShareEnabled()
        val password = prefs.getLanSharePassword()
        val auth = prefs.isLanShareAuthRequired()

        XrayEngine.stop()
        val geoDir = GeoAssets.install(this@MeowVpnService)
        var ok = XrayEngine.startWithBalancer(servers, enabled, password, auth, geoDir)
        var lanOn = ok && enabled && (!auth || !password.isNullOrEmpty())
        if (!ok) {
            Log.e(TAG, "Xray failed to restart with LAN sharing; retrying without it")
            ok = XrayEngine.startWithBalancer(servers, geoDir = geoDir)
            lanOn = false
        }

        if (!isRunning) {
            // The VPN was stopped while we were restarting; don't leave Xray running.
            XrayEngine.stop()
            return@withLock false
        }

        withContext(Dispatchers.Main) {
            if (ok) {
                activeServers = servers
                lanShareAuthApplied = auth
                lanShareActive = lanOn
            } else {
                // Keep the tunnel up: closing it would let traffic bypass the proxy.
                // The watchdog's next health check fails and retries.
                Log.e(TAG, "Xray could not be restarted; traffic is blocked until it recovers")
                lanShareActive = false
                updateNotification("Traffic blocked, retrying...", 0)
            }
        }
        ok
    }

    // ---- Health monitoring and automatic server switching ---------------------------------

    /**
     * While connected, checks every [HEALTH_CHECK_INTERVAL_MS] (and right after a network change)
     * that traffic really flows through the selected server. After two failed probes it looks for
     * working servers again and restarts Xray with them, so a server that dies mid-session, or one
     * that only works on the previous network, no longer leaves the VPN stuck.
     */
    private fun startWatchdog() {
        stopWatchdog()
        registerNetworkCallback()
        watchdogJob = serviceScope.launch {
            var failures = 0
            var offline = false
            var checks = 0
            while (isActive && isRunning) {
                // After a failure retry sooner at first (15s, 30s, 60s) up to a cap, so a network that
                // comes back is noticed quickly without scanning in a tight loop.
                val wait = if (failures == 0) {
                    HEALTH_CHECK_INTERVAL_MS
                } else {
                    minOf(RECOVERY_BASE_DELAY_MS shl minOf(failures - 1, 3), MAX_RECOVERY_BACKOFF_MS)
                }
                val networkChanged = withTimeoutOrNull(wait) { healthKick.receive() } != null
                if (!isRunning) break

                // A hotspot or Wi-Fi that appeared or changed needs new LAN rules.
                if (lanShareActive && LanShareManager.localNetworks().subnets != XrayEngine.appliedLanSubnets) {
                    applyLanShare()
                }

                if (!hasUnderlyingInternet()) {
                    // Airplane mode, no signal, Wi-Fi dropped: nothing to fix until it is back.
                    if (!offline) {
                        offline = true
                        Log.i(TAG, "No network; waiting for it to come back")
                        updateNotification("Waiting for network...", 0)
                    }
                    failures = 0
                    continue
                }
                if (networkChanged) {
                    pool.clear()
                    delay(NETWORK_SETTLE_MS)
                }

                // After a network change give the new link a few seconds to come up before judging.
                val healthy = probeTunnel(attempts = if (networkChanged || offline) 4 else 2)
                if (healthy) {
                    if ((failures > 0 || offline) && isRunning) {
                        Log.i(TAG, "Connection is working again")
                        updateNotification("Connected to ${activeServers.firstOrNull()?.remark ?: ""}", 0)
                    }
                    failures = 0
                    offline = false
                    if (++checks % STANDBY_EVERY == 0) maintainStandbys()
                    continue
                }

                offline = false
                failures++
                Log.w(TAG, "Connection check failed ($failures); switching")
                failOver()
            }
        }
    }

    /** True if every attempt (spaced 2s, 4s, ...) fails; one success is enough. */
    private suspend fun probeTunnel(attempts: Int): Boolean {
        repeat(attempts) { attempt ->
            if (!isRunning) return false
            if (ConnectionProbe.isHealthy()) return true
            if (attempt < attempts - 1) delay(PROBE_RETRY_DELAY_MS * (attempt + 1))
        }
        return false
    }

    /**
     * Whether any non-VPN network claims internet access. The "validated" flag is deliberately not
     * required: where Google's connectivity check is blocked, Android marks working networks as
     * unvalidated, and the VPN servers may still be reachable.
     */
    @Suppress("DEPRECATION")
    private fun hasUnderlyingInternet(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        return try {
            cm.allNetworks.any { network ->
                val caps = cm.getNetworkCapabilities(network)
                caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        } catch (e: Exception) {
            true
        }
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
        val callback = networkCallback
        networkCallback = null
        if (callback != null) {
            try {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "Could not unregister network callback", e)
            }
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        var seenInitialNetwork = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // The first callback only reports the network we are already on.
                if (!seenInitialNetwork) {
                    seenInitialNetwork = true
                    return
                }
                healthKick.trySend(Unit)
            }

            override fun onLost(network: Network) {
                healthKick.trySend(Unit)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Could not register network callback", e)
        }
    }

    // ---- Switching ------------------------------------------------------------------------

    private suspend fun <T> switching(block: suspend () -> T): T? {
        // A switch already under way answers this request too.
        if (!switchMutex.tryLock()) return null
        return try {
            block()
        } finally {
            switchMutex.unlock()
        }
    }

    /** The "Switch server" button: always moves to a different host. */
    private suspend fun switchServer() {
        switching {
            val current = activeServers.firstOrNull() ?: return@switching
            Log.i(TAG, "Switch requested by user, leaving $current")
            updateNotification("Switching server...", 0)
            pool.penalize(current)
            moveAway(current)
        }
    }

    /** The active server stopped answering. */
    private suspend fun failOver() {
        switching {
            val current = activeServers.firstOrNull() ?: return@switching
            Log.i(TAG, "Active server failed: $current")
            updateNotification("Connection lost, switching...", 0)
            pool.record(current, null)
            pool.penalize(current)
            moveAway(current)
        }
    }

    /** Tries tested standbys first (about a second each); scans only if none of them works. */
    private suspend fun moveAway(current: ServerConfig) {
        var ready = pool.ready(activeServers, current.address)
        if (ready.isEmpty()) {
            probeStandbys()
            ready = pool.ready(activeServers, current.address)
        }
        for (next in ready.take(3)) {
            if (!isRunning) return
            if (!activate(next)) continue
            Log.i(TAG, "Trying standby $next")
            if (ConnectionProbe.isHealthyFast()) {
                Log.i(TAG, "Switched to $next")
                return
            }
            Log.i(TAG, "$next did not answer")
            pool.record(next, null)
        }
        scanForServers(current.address)
    }

    /** Restarts Xray with [server] as the active one and a refreshed set of standbys. */
    private suspend fun activate(server: ServerConfig): Boolean {
        val candidates = (activeServers + prefs.loadTopServers() + prefs.loadServers().shuffled())
            .distinctBy { it.id }
        lastSwitch = System.currentTimeMillis()
        if (!restartXray(pool.members(server, candidates))) return false
        updateNotification("Connected to ${server.remark}", 0)
        return true
    }

    /** Probes every standby at once, through the running Xray; traffic is not interrupted. */
    private suspend fun probeStandbys() {
        val loaded = activeServers
        val latencies = coroutineScope {
            loaded.indices.drop(1).map { index ->
                async { index to ConnectionProbe.latency(XrayConfigBuilder.PROBE_PORT + index) }
            }.awaitAll()
        }
        if (activeServers !== loaded) return
        latencies.forEach { (index, latency) -> pool.record(loaded[index], latency) }
    }

    private suspend fun maintainStandbys() {
        probeStandbys()
        val active = activeServers.firstOrNull() ?: return
        // No usable standby: load other candidates (a short blip, so not too often).
        if (pool.ready(activeServers, active.address).isEmpty() &&
            System.currentTimeMillis() - lastSwitch > REFILL_INTERVAL_MS
        ) {
            switching { activate(active) }
        }
    }

    /** Last resort: test servers from scratch and load the fastest ones. */
    private suspend fun scanForServers(excludeHost: String) {
        if (!isRunning) return
        updateNotification("Finding a working server...", 0)

        val all = (prefs.loadTopServers() + prefs.loadServers().shuffled()).distinctBy { it.id }
        val candidates = all.filter { it.address != excludeHost }.take(MAX_RECOVERY_CANDIDATES)

        // pingBatch needs the shared core idle. The tunnel stays up, so nothing leaks meanwhile.
        XrayEngine.mutex.withLock { XrayEngine.stop() }

        val alive = mutableListOf<Pair<ServerConfig, Long>>()
        for (chunk in candidates.chunked(10)) {
            if (!isRunning) return
            val results = XrayEngine.pingChunk(chunk, timeoutSeconds = 5) { isRunning }
            Log.d(TAG, "Recovery scan: ${results.count { it.second > 0 }} of ${chunk.size} alive")
            alive += results.filter { it.second > 0 }
            if (alive.size >= ServerPool.SIZE / 2) break
        }
        if (!isRunning) return

        if (alive.isEmpty()) {
            Log.w(TAG, "No working server found; will retry")
            // Keep a core running so traffic flows again as soon as the network or a server returns.
            restartXray(activeServers)
            updateNotification("No working server, retrying...", 0)
            return
        }

        alive.forEach { pool.record(it.first, it.second) }
        val ordered = alive.sortedBy { it.second }.map { it.first }.distinctBy { it.address }
        prefs.saveTopServers((ordered + prefs.loadTopServers().filter { s -> ordered.none { it.id == s.id } }).take(20))
        activate(ordered.first())
    }

    private fun establishAndStart(server: ServerConfig) {
        try {
            val builder = Builder()
            builder.setSession("MeowVPN")
            builder.addAddress(TUN_IPV4, 32)
            builder.addRoute("0.0.0.0", 0)
            // No IPv6 address or route on purpose: Android then blocks IPv6 (nothing leaks) and
            // apps use IPv4. Many proxy servers cannot reach IPv6 destinations.
            builder.setMtu(TUN_MTU)
            builder.addDnsServer("1.1.1.1")
            builder.addDnsServer("8.8.8.8")
            builder.setBlocking(true)
            builder.addDisallowedApplication(packageName)

            val pfd = builder.establish() ?: run {
                Log.e(TAG, "Failed to establish TUN")
                cleanupAfterFailure()
                return
            }
            tunFd = pfd

            val configFile = File(filesDir, "hev-config.yml")
            configFile.writeText(HevConfigBuilder.build(TUN_MTU, TUN_IPV4, File(filesDir, "hev.log").absolutePath))
            hevConfigFile = configFile

            if (!HevTunnel.start(configFile, pfd.fd)) {
                Log.e(TAG, "HevTunnel failed to start")
                cleanupAfterFailure()
                return
            }

            isRunning = true
            updateJob?.cancel()
            updateJob = serviceScope.launch {
                while (isActive) {
                    val ok = ConfigUpdater.update(this@MeowVpnService, throughProxy = true)
                    delay(if (ok) UPDATE_INTERVAL_MS else UPDATE_RETRY_MS)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to establish VPN", t)
            cleanupAfterFailure()
        }
    }

    /**
     * No server answered. First rescan the whole current list (the remembered best ones may be
     * stale), then fall back to the list inside the APK. Returns false when nothing is left.
     */
    private suspend fun retryStart(attempt: Int): Boolean {
        val fallback = when (attempt) {
            0 -> null
            1 -> ConfigUpdater.bundled(this).ifEmpty { return false }
            else -> return false
        }
        prefs.saveTopServers(emptyList())
        withContext(Dispatchers.Main) {
            startJob = null
            startVpn(attempt + 1, fallback)
        }
        return true
    }

    private fun scheduleBackgroundPinger() {
        val constraints = Constraints.Builder()
            // Background re-testing is only worth it on Wi-Fi; connecting re-tests servers anyway.
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<BackgroundPingerWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "MeowVpnPinger",
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    private fun stopVpn() {
        Log.i(TAG, "Stopping VPN")
        // Flip the state first: an Xray restart that is in flight checks it and shuts down again.
        isRunning = false
        isStarting = false
        lanShareActive = false
        stopWatchdog()
        startJob?.cancel()
        startJob = null
        updateJob?.cancel()
        updateJob = null
        lanApplyJob?.cancel()
        lanApplyJob = null
        activeServers = emptyList()
        HevTunnel.stop()
        XrayEngine.stop()

        tunFd?.close()
        tunFd = null
        hevConfigFile?.delete()
        hevConfigFile = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupAfterFailure() {
        isRunning = false
        lanShareActive = false
        stopWatchdog()
        HevTunnel.stop()
        XrayEngine.stop()
        tunFd?.close()
        tunFd = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        job.cancel()
        stopVpn()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Meow VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = "VPN connection status"
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, progress: Int): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Meow VPN")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Disconnect", stopPendingIntent())

        if (isRunning) builder.addAction(0, "Switch server", switchPendingIntent())

        if (progress in 1..99) {
            builder.setProgress(100, progress, false)
            builder.setSubText("$progress%")
        }

        return builder.build()
    }

    private fun stopPendingIntent(): PendingIntent {
        val intent = Intent(this, MeowVpnService::class.java).setAction(ACTION_STOP)
        return PendingIntent.getService(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun switchPendingIntent(): PendingIntent {
        val intent = Intent(this, MeowVpnService::class.java).setAction(ACTION_SWITCH)
        return PendingIntent.getService(
            this, 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun updateNotification(text: String, progress: Int = 0) {
        // After a disconnect, a task still winding down must not bring the notification back.
        if (!isBusy) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text, progress))
    }
}