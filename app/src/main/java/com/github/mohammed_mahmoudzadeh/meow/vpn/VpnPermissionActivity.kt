package com.github.mohammed_mahmoudzadeh.meow.vpn

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.service.MeowVpnService

class VpnPermissionActivity : Activity() {

    private val tag = "VpnPermissionActivity"
    private val reqVpnPermission = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val intent = VpnService.prepare(this)
        if (intent != null) {
            Log.i(tag, "Requesting VPN permission...")
            startActivityForResult(intent, reqVpnPermission)
        } else {
            Log.i(tag, "VPN permission already granted")
            startVpnService()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqVpnPermission) {
            if (resultCode == RESULT_OK) {
                Log.i(tag, "VPN permission granted")
                startVpnService()
            } else {
                Log.w(tag, "VPN permission denied")
                finish()
            }
        }
    }

    private fun startVpnService() {
        val intent = Intent(this, MeowVpnService::class.java).apply {
            action = MeowVpnService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        finish()
    }
}