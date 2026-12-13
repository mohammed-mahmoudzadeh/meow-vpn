package com.github.mohammed_mahmoudzadeh.meow.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import com.github.mohammed_mahmoudzadeh.meow.vpn.R
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.HevConfigBuilder
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.SubscriptionParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.HevTunnel
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.XrayEngine
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.SubscriptionManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import kotlinx.coroutines.*
import java.io.File

class MeowVpnService : VpnService() {

    companion object {
        private const val TAG = "MeowVpnService"
        private const val CHANNEL_ID = "meow_vpn_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.github.mohammed_mahmoudzadeh.meow.vpn.START"
        const val ACTION_STOP = "com.github.mohammed_mahmoudzadeh.meow.vpn.STOP"

        // Temporary test subscription URL. Replace with your real one later.
        private const val TEST_SUBSCRIPTION_URL = "https://example.com/sub"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var tunFd: ParcelFileDescriptor? = null
    private var hevConfigFile: File? = null
    private lateinit var prefs: ServerPreferences

    private val job = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + job)

    override fun onCreate() {
        super.onCreate()
        prefs = ServerPreferences(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIFICATION_ID, buildNotification("Connecting..."))
                startVpn()
                return START_STICKY
            }
        }
    }

    private fun startVpn() {
        if (isRunning) {
            Log.w(TAG, "VPN is already running")
            return
        }

        serviceScope.launch {
            try {
                // 1. Try to load from subscription URL (if exists) or fallback to assets
                var servers = prefs.loadServers()
                
                if (servers.isEmpty()) {
                    Log.i(TAG, "Server list empty. Trying to fetch from subscription URL...")
                    val subscriptionUrl = prefs.getSubscriptionUrl() ?: TEST_SUBSCRIPTION_URL
                    
                    val fetchSuccess = SubscriptionManager.updateSubscription(subscriptionUrl, this@MeowVpnService)
                    if (fetchSuccess) {
                        servers = prefs.loadServers()
                    }
                }

                // 2. If still empty, load from assets
                if (servers.isEmpty()) {
                    Log.i(TAG, "Loading fallback configs from assets...")
                    servers = loadServersFromAssets()
                }

                if (servers.isEmpty()) {
                    Log.e(TAG, "No server config available")
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                    return@launch
                }

                // 3. Try up to 5 servers one by one
                var connected = false
                val serversToTest = servers.take(5)
                
                for (server in serversToTest) {
                    Log.i(TAG, "Testing connection to: ${server.remark} (${server.address})...")
                    
                    XrayEngine.stop()
                    
                    val started = XrayEngine.start(server)
                    if (started) {
                        Log.i(TAG, "Successfully connected to server: ${server.remark}")
                        prefs.saveSelectedServer(server.id)
                        connected = true
                        
                        withContext(Dispatchers.Main) {
                            establishAndStart(server)
                        }
                        break
                    } else {
                        Log.w(TAG, "Failed to connect to server: ${server.remark}")
                    }
                }

                if (!connected) {
                    Log.e(TAG, "All tested servers failed. Cannot start VPN.")
                    withContext(Dispatchers.Main) { cleanupAfterFailure() }
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error in startVpn", e)
                withContext(Dispatchers.Main) { cleanupAfterFailure() }
            }
        }
    }

    private fun establishAndStart(server: ServerConfig) {
        try {
            val builder = Builder()
            builder.setSession("MeowVPN")
            builder.addAddress("10.10.14.1", 32)
            builder.addRoute("0.0.0.0", 0)
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
            builder.setMtu(8500)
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
            configFile.writeText(HevConfigBuilder.build(8500, "10.10.14.1"))
            hevConfigFile = configFile

            // NOTE: Xray is already started in startVpn(), so we don't start it again here.
            
            if (!HevTunnel.start(configFile, pfd.fd)) {
                Log.e(TAG, "HevTunnel failed to start")
                cleanupAfterFailure()
                return
            }

            isRunning = true
            updateNotification("Connected to ${server.remark}")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to establish VPN", t)
            cleanupAfterFailure()
        }
    }

    private fun loadServersFromAssets(): List<ServerConfig> {
        return try {
            val inputStream = assets.open("default_configs.txt")
            val content = inputStream.bufferedReader().use { it.readText() }
            val servers = SubscriptionParser.parseSubscriptionContent(content)
            if (servers.isNotEmpty()) {
                prefs.saveServers(servers)
            }
            servers
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load fallback configs", e)
            emptyList()
        }
    }

    private fun stopVpn() {
        Log.i(TAG, "Stopping VPN")
        HevTunnel.stop()
        XrayEngine.stop()

        tunFd?.close()
        tunFd = null
        hevConfigFile?.delete()
        hevConfigFile = null

        isRunning = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanupAfterFailure() {
        HevTunnel.stop()
        XrayEngine.stop()
        tunFd?.close()
        tunFd = null
        isRunning = false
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

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Meow VPN")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_vpn_tile)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }
}