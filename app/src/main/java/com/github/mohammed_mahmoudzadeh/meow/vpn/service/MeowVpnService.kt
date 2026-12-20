package com.github.mohammed_mahmoudzadeh.meow.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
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
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.DefaultConfigsCrypto
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.HevConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.SubscriptionParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.HevTunnel
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.XrayEngine
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.BackgroundPingerWorker
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.DownloadTester
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.SubscriptionManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import kotlinx.coroutines.*
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

class MeowVpnService : VpnService() {

    companion object {
        private const val TAG = "MeowVpnService"
        private const val CHANNEL_ID = "meow_vpn_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.github.mohammed_mahmoudzadeh.meow.vpn.START"
        const val ACTION_STOP = "com.github.mohammed_mahmoudzadeh.meow.vpn.STOP"

        /** Re-applies the LAN sharing settings to a running VPN without disconnecting it. */
        const val ACTION_APPLY_LAN = "com.github.mohammed_mahmoudzadeh.meow.vpn.APPLY_LAN"

        private const val TUN_MTU = 1500
        private const val TUN_IPV4 = "10.10.14.1"

        private const val TEST_SUBSCRIPTION_URL = "https://example.com/sub"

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

    @Volatile
    private var lanApplyJob: Job? = null

    /** The servers the running Xray instance was started with. */
    @Volatile
    private var activeServers: List<ServerConfig> = emptyList()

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

    private fun startVpn() {
        if (isRunning || startJob?.isActive == true) {
            Log.w(TAG, "VPN is already running or starting")
            return
        }

        isStarting = true
        startJob = serviceScope.launch {
            try {
                updateNotification("Loading servers...", 0)
                var servers = prefs.loadServers()
                if (servers.isEmpty()) {
                    val subUrl = prefs.getSubscriptionUrl() ?: TEST_SUBSCRIPTION_URL
                    SubscriptionManager.updateSubscription(subUrl, this@MeowVpnService)
                    servers = prefs.loadServers()
                }
                if (servers.isEmpty()) {
                    servers = loadServersFromAssets()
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
                        updateNotification("No working servers found.", 0)
                        withContext(Dispatchers.Main) { cleanupAfterFailure() }
                        return@launch
                    }

                    var bestServer: ServerConfig? = null
                    var bestSpeed = 0.0
                    val serversToSpeedTest = aliveServers.take(5)
                    
                    for ((index, server) in serversToSpeedTest.withIndex()) {
                        val progress = 90 + ((index.toFloat() / serversToSpeedTest.size) * 10).toInt()
                        updateNotification("Testing speed...", progress)
                        
                        XrayEngine.stop()
                        if (XrayEngine.start(server)) {
                            val speed = DownloadTester.testSpeed()
                            Log.d(TAG, "Speed test ${server.address}:${server.port} (${server.network}): ${"%.1f".format(speed)} KB/s")
                            if (speed > bestSpeed) {
                                bestSpeed = speed
                                bestServer = server
                            }
                        }
                        XrayEngine.stop()
                    }

                    if (bestServer == null) bestServer = aliveServers.first()
                    val top20 = (listOf(bestServer) + aliveServers.filter { it.id != bestServer?.id }.take(19))
                    prefs.saveTopServers(top20)
                    topServers = top20
                }

                // Final check: use pingChunk (real network test) instead of pingOnly
                val finalCheck = XrayEngine.pingChunk(topServers, timeoutSeconds = 5)
                val anyAlive = finalCheck.any { it.second > 0 }

                if (!anyAlive) {
                    Log.e(TAG, "All top servers are unreachable. Aborting VPN startup.")
                    updateNotification("All servers unreachable. VPN not started.", 0)
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                    return@launch
                }

                // Put the servers that just answered first (fastest first). The first one is the
                // balancer's fallback, so it must not be a server that is currently down.
                val aliveNow = finalCheck.filter { it.second > 0 }.sortedBy { it.second }.map { it.first }
                topServers = aliveNow + topServers.filter { s -> aliveNow.none { it.id == s.id } }

                // Restart Xray with Balancer to initialize observatory
                Log.i(TAG, "Restarting Xray with Balancer to initialize observatory...")
                XrayEngine.stop()
                
                val lanShareEnabled = prefs.isLanShareEnabled()
                val lanSharePassword = prefs.getLanSharePassword()
                val lanShareAuth = prefs.isLanShareAuthRequired()
                val started = XrayEngine.startWithBalancer(topServers, lanShareEnabled, lanSharePassword, lanShareAuth)
                lanShareActive = started && lanShareEnabled && (!lanShareAuth || !lanSharePassword.isNullOrEmpty())
                lanShareAuthApplied = lanShareAuth
                if (started) activeServers = topServers
                
                if (started) {
                    withContext(Dispatchers.Main) {
                        establishAndStart(topServers.first())
                        updateNotification("Connected to ${topServers.first().remark}", 0)
                    }
                } else {
                    Log.e(TAG, "Xray failed to start with top servers.")
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                }

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error in startVpn", e)
                withContext(Dispatchers.Main) { cleanupAfterFailure() }
            } finally {
                isStarting = false
            }
        }
    }

    /**
     * Restarts only the Xray core with the current LAN sharing preferences. The TUN interface and
     * the tunnel stay up, so the user is not disconnected (connections blip for a moment).
     */
    private fun applyLanShare() {
        val previous = lanApplyJob
        lanApplyJob = serviceScope.launch {
            previous?.join()
            val servers = activeServers
            if (!isRunning || servers.isEmpty()) return@launch

            val enabled = prefs.isLanShareEnabled()
            val password = prefs.getLanSharePassword()
            val auth = prefs.isLanShareAuthRequired()

            XrayEngine.stop()
            var ok = XrayEngine.startWithBalancer(servers, enabled, password, auth)
            var lanOn = ok && enabled && (!auth || !password.isNullOrEmpty())
            if (!ok) {
                Log.e(TAG, "Xray failed to restart with LAN sharing; retrying without it")
                ok = XrayEngine.startWithBalancer(servers)
                lanOn = false
            }

            if (!isRunning) {
                // The VPN was stopped while we were restarting; don't leave Xray running.
                XrayEngine.stop()
                return@launch
            }

            withContext(Dispatchers.Main) {
                if (ok) {
                    lanShareAuthApplied = auth
                    lanShareActive = lanOn
                } else {
                    Log.e(TAG, "Xray could not be restarted; stopping VPN")
                    cleanupAfterFailure()
                }
            }
        }
    }

    private fun establishAndStart(server: ServerConfig) {
        try {
            val builder = Builder()
            builder.setSession("MeowVPN")
            builder.addAddress(TUN_IPV4, 32)
            builder.addRoute("0.0.0.0", 0)
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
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
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to establish VPN", t)
            cleanupAfterFailure()
        }
    }

    private fun loadServersFromAssets(): List<ServerConfig> {
        val content = readDefaultConfigs() ?: return emptyList()
        val servers = SubscriptionParser.parseSubscriptionContent(content)
        if (servers.isNotEmpty()) {
            prefs.saveServers(servers)
        }
        return servers
    }

    /** The default configs ship encrypted; see tools/meow_crypt.py. */
    private fun readDefaultConfigs(): String? {
        return try {
            val encrypted = assets.open(DefaultConfigsCrypto.ENCRYPTED_ASSET).use { it.readBytes() }
            val publicKey = assets.open(DefaultConfigsCrypto.PUBLIC_KEY_ASSET).bufferedReader().use { it.readText() }
            String(DefaultConfigsCrypto.decrypt(encrypted, publicKey), Charsets.UTF_8)
        } catch (e: FileNotFoundException) {
            Log.w(TAG, "No bundled default configs")
            null
        } catch (e: DefaultConfigsCrypto.DecryptException) {
            Log.e(TAG, "Bundled default configs were rejected: ${e.message}")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load bundled default configs", e)
            null
        }
    }

    private fun scheduleBackgroundPinger() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<BackgroundPingerWorker>(30, TimeUnit.MINUTES)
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
        startJob?.cancel()
        startJob = null
        lanApplyJob?.cancel()
        lanApplyJob = null
        activeServers = emptyList()
        HevTunnel.stop()
        XrayEngine.stop()

        tunFd?.close()
        tunFd = null
        hevConfigFile?.delete()
        hevConfigFile = null

        isRunning = false
        lanShareActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupAfterFailure() {
        HevTunnel.stop()
        XrayEngine.stop()
        tunFd?.close()
        tunFd = null
        isRunning = false
        lanShareActive = false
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
            .setSmallIcon(R.drawable.ic_vpn_tile)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Disconnect", stopPendingIntent())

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

    private fun updateNotification(text: String, progress: Int = 0) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text, progress))
    }
}