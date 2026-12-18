package com.github.mohammed_mahmoudzadeh.meow.vpn

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import com.github.mohammed_mahmoudzadeh.meow.vpn.service.MeowVpnService
import com.google.android.material.materialswitch.MaterialSwitch

class LanShareSettingsActivity : AppCompatActivity() {

    private lateinit var prefs: ServerPreferences
    private lateinit var switchLanShare: MaterialSwitch
    private lateinit var textStatus: TextView
    private lateinit var textAddress: TextView
    private lateinit var textPassword: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lan_share)

        prefs = ServerPreferences(this)

        switchLanShare = findViewById(R.id.switchLanShare)
        textStatus = findViewById(R.id.textStatus)
        textAddress = findViewById(R.id.textAddress)
        textPassword = findViewById(R.id.textPassword)

        switchLanShare.isChecked = prefs.isLanShareEnabled()
        switchLanShare.setOnCheckedChangeListener { _, isChecked ->
            prefs.setLanShareEnabled(isChecked)
            if (isChecked && prefs.getLanSharePassword().isNullOrEmpty()) {
                prefs.setLanSharePassword(LanShareManager.generatePassword())
            }
            updateStatus()
        }

        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        if (!prefs.isLanShareEnabled()) {
            textStatus.text = "Status: Disabled"
            textAddress.text = "Address: —"
            textPassword.text = "Password: —"
            return
        }

        if (!MeowVpnService.isRunning) {
            textStatus.text = "Status: VPN not connected"
            textAddress.text = "Address: —"
            textPassword.text = "Password: —"
            return
        }

        val ip = LanShareManager.getLocalIpAddress(this)
        val password = prefs.getLanSharePassword() ?: "—"

        textStatus.text = "Status: Enabled"
        textAddress.text = "Address: ${ip ?: "Unavailable"}:1080"
        textPassword.text = "Password: $password"
    }
}