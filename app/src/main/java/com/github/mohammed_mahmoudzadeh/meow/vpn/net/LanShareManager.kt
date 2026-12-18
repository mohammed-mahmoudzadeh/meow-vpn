package com.github.mohammed_mahmoudzadeh.meow.vpn.net

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.security.SecureRandom

object LanShareManager {
    private const val PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private const val PASSWORD_LENGTH = 12

    fun generatePassword(): String {
        val random = SecureRandom()
        val sb = StringBuilder(PASSWORD_LENGTH)
        repeat(PASSWORD_LENGTH) {
            sb.append(PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)])
        }
        return sb.toString()
    }

    fun getLocalIpAddress(context: Context): String? {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivityManager.activeNetwork ?: return null
        val linkProperties = connectivityManager.getLinkProperties(activeNetwork) ?: return null

        for (linkAddress in linkProperties.linkAddresses) {
            val address = linkAddress.address
            if (address is Inet4Address && !address.isLoopbackAddress) {
                return address.hostAddress
            }
        }
        return null
    }
}