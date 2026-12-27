package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig
import com.github.mohammed_mahmoudzadeh.meow.vpn.core.XrayEngine
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import com.github.mohammed_mahmoudzadeh.meow.vpn.service.MeowVpnService
import kotlinx.coroutines.sync.withLock

class BackgroundPingerWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    private val tag = "BackgroundPinger"

    override suspend fun doWork(): Result {
        // Xray is a single shared core: stopping/starting it here would kill a live VPN session.
        if (MeowVpnService.isBusy) {
            Log.i(tag, "VPN is active or starting; skipping background ping test.")
            return Result.success()
        }

        Log.i(tag, "Starting background ping test...")
        var updated = ConfigUpdater.update(applicationContext, throughProxy = false)
        ConfigUpdater.apply(applicationContext)
        val prefs = ServerPreferences(applicationContext)
        
        val allServers = prefs.loadServers()
        if (allServers.isEmpty()) {
            Log.w(tag, "No servers to ping.")
            return Result.success()
        }

        val aliveServers = mutableListOf<ServerConfig>()
        
        // Ping all servers in chunks of 10 (using the new pingChunk function)
        val chunks = allServers.chunked(10)
        for (chunk in chunks) {
            if (MeowVpnService.isBusy) return Result.success()
            // We can pass a shorter timeout for background tasks to save resources
            val results = XrayEngine.pingChunk(chunk, timeoutSeconds = 5) { !MeowVpnService.isBusy }
            aliveServers.addAll(results.filter { it.second > 0 }.map { it.first })
        }

        if (aliveServers.isEmpty()) {
            Log.w(tag, "No alive servers found during background ping.")
            return Result.success()
        }

        Log.i(tag, "Found ${aliveServers.size} alive servers. Testing speed for top 5...")
        
        // Test speed for top 5 alive servers
        val serversToSpeedTest = aliveServers.take(5)
        var bestServer: ServerConfig? = null
        var bestSpeed = 0.0

        for (server in serversToSpeedTest) {
            // The lock makes a connect that starts now wait until this test has released the core.
            XrayEngine.mutex.withLock {
                if (MeowVpnService.isBusy) return Result.success()
                XrayEngine.stop()
                try {
                    if (XrayEngine.start(server)) {
                        // Direct download failed: try again through this server.
                        if (!updated) updated = ConfigUpdater.update(applicationContext, throughProxy = true)
                        val speed = DownloadTester.testSpeed()
                        if (speed > bestSpeed) {
                            bestSpeed = speed
                            bestServer = server
                        }
                    }
                } finally {
                    XrayEngine.stop()
                }
            }
        }

        if (MeowVpnService.isBusy) return Result.success()

        if (bestServer != null) {
            // Save best server + 9 other alive servers
            val top10 = (listOf(bestServer) + aliveServers.filter { it.id != bestServer.id }.take(9))
            prefs.saveTopServers(top10)
            Log.i(tag, "Updated top servers. Best: ${bestServer.remark} with speed $bestSpeed KB/s")
        } else {
            Log.w(tag, "Speed test failed for all servers.")
        }

        return Result.success()
    }
}
