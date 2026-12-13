package com.github.mohammed_mahmoudzadeh.meow.vpn.core

import android.util.Log
import hev.htproxy.TProxyService
import java.io.File

object HevTunnel {
    private const val TAG = "HevTunnel"

    fun start(configFile: File, fd: Int): Boolean {
        return try {
            val started = TProxyService.TProxyStartService(configFile.absolutePath, fd)
            Log.i(TAG, "Start result: $started")
            started
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start HevTunnel", e)
            false
        }
    }

    fun stop() {
        try {
            if (TProxyService.TProxyIsRunning()) {
                TProxyService.TProxyStopService()
                Log.i(TAG, "Stopped HevTunnel")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop HevTunnel", e)
        }
    }
}
