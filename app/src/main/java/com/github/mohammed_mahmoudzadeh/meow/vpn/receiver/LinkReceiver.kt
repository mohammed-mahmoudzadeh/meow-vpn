package com.github.mohammed_mahmoudzadeh.meow.vpn.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.github.mohammed_mahmoudzadeh.meow.vpn.config.ShareLinkParser
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences

class LinkReceiver : BroadcastReceiver() {
    private val tag = "LinkReceiver"

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (sharedText != null) {
                Log.i(tag, "Received link: ${sharedText.take(20)}...")
                val serverConfig = ShareLinkParser.parse(sharedText)
                if (serverConfig != null) {
                    val prefs = ServerPreferences(context)
                    val currentServers = prefs.loadServers().toMutableList()
                    if (currentServers.none { it.id == serverConfig.id }) {
                        currentServers.add(serverConfig)
                        prefs.saveServers(currentServers)
                        Log.i(tag, "Saved new server: ${serverConfig.remark}")
                    } else {
                        Log.w(tag, "Server already exists")
                    }
                } else {
                    Log.e(tag, "Failed to parse shared text as a valid VLESS link")
                }
            }
        }
    }
}