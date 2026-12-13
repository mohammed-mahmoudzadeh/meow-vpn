package com.github.mohammed_mahmoudzadeh.meow.vpn.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.VpnPermissionActivity

class MeowTileService : TileService() {
    private val tag = "MeowTileService"

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()

        if (MeowVpnService.isRunning) {
            stopVpn()
        } else {
            startVpn()
        }
    }

    private fun startVpn() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            val permissionIntent = Intent(this, VpnPermissionActivity::class.java)
            permissionIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(permissionIntent)
            Log.i(tag, "Launching VpnPermissionActivity for permission")
        } else {
            val serviceIntent = Intent(this, MeowVpnService::class.java).apply {
                action = MeowVpnService.ACTION_START
            }
            startForegroundService(serviceIntent)
            updateTileState()
        }
    }

    private fun stopVpn() {
        val serviceIntent = Intent(this, MeowVpnService::class.java).apply {
            action = MeowVpnService.ACTION_STOP
        }
        startService(serviceIntent)
        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        if (MeowVpnService.isRunning) {
            tile.state = Tile.STATE_ACTIVE
            tile.label = "Meow VPN (On)"
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Meow VPN (Off)"
        }
        tile.updateTile()
    }
}