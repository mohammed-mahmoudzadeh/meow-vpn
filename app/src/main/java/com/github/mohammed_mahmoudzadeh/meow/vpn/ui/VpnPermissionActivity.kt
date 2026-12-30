package com.github.mohammed_mahmoudzadeh.meow.vpn.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.service.MeowVpnService

class VpnPermissionActivity : Activity() {

    private val tag = "VpnPermissionActivity"
    private val reqVpnPermission = 1001
    private val reqNotificationPermission = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // After a configuration change or process restore the system re-delivers the pending
        // permission result; don't open a second dialog on top of it.
        if (savedInstanceState != null) return

        val intent = VpnService.prepare(this)
        if (intent != null) {
            Log.i(tag, "Requesting VPN permission...")
            startActivityForResult(intent, reqVpnPermission)
        } else {
            Log.i(tag, "VPN permission already granted")
            continueAfterVpnPermission()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqVpnPermission) {
            if (resultCode == RESULT_OK) {
                Log.i(tag, "VPN permission granted")
                continueAfterVpnPermission()
            } else {
                Log.w(tag, "VPN permission denied")
                finish()
            }
        }
    }

    /** Android 13+ hides the VPN notification unless the user allows notifications. */
    private fun continueAfterVpnPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), reqNotificationPermission)
        } else {
            startVpnService()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqNotificationPermission) {
            // The VPN works without the notification permission, so connect either way.
            startVpnService()
        }
    }

    private fun startVpnService() {
        val intent = Intent(this, MeowVpnService::class.java).apply {
            action = MeowVpnService.ACTION_START
        }
        startForegroundService(intent)
        finish()
    }
}
