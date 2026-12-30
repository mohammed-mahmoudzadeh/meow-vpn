package com.github.mohammed_mahmoudzadeh.meow.vpn.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.ui.VpnPermissionActivity

class MeowTileService : TileService() {
    private val tag = "MeowTileService"

    private val stateListener: () -> Unit = { updateTileState() }

    override fun onStartListening() {
        super.onStartListening()
        MeowVpnService.addStateListener(stateListener)
        updateTileState()
    }

    override fun onStopListening() {
        MeowVpnService.removeStateListener(stateListener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        // Starting needs the unlocked device (it may have to show the VPN permission dialog).
        if (isLocked) {
            unlockAndRun { toggle() }
        } else {
            toggle()
        }
    }

    private fun toggle() {
        if (MeowVpnService.isBusy) {
            stopVpn()
        } else {
            startVpn()
        }
    }

    private fun startVpn() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            launchPermissionActivity()
        } else {
            val serviceIntent = Intent(this, MeowVpnService::class.java).apply {
                action = MeowVpnService.ACTION_START
            }
            // Show feedback right away; the state listener confirms it a moment later.
            showTile(Tile.STATE_ACTIVE, "…")
            startForegroundService(serviceIntent)
        }
    }

    private fun launchPermissionActivity() {
        val permissionIntent = Intent(this, VpnPermissionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        Log.i(tag, "Launching VpnPermissionActivity for permission")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The Intent overload throws on Android 14+.
            val pending = PendingIntent.getActivity(
                this, 0, permissionIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(permissionIntent)
        }
    }

    private fun stopVpn() {
        val serviceIntent = Intent(this, MeowVpnService::class.java).apply {
            action = MeowVpnService.ACTION_STOP
        }
        showTile(Tile.STATE_INACTIVE, "Off")
        startService(serviceIntent)
    }

    private fun updateTileState() {
        when {
            MeowVpnService.isRunning -> showTile(Tile.STATE_ACTIVE, "On")
            MeowVpnService.isStarting -> showTile(Tile.STATE_ACTIVE, "…")
            else -> showTile(Tile.STATE_INACTIVE, "Off")
        }
    }

    private fun showTile(state: Int, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = "Meow VPN"
        tile.subtitle = subtitle
        tile.updateTile()
    }
}
