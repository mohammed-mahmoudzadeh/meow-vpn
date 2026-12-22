package com.github.mohammed_mahmoudzadeh.meow.vpn.routing

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Xray cannot read files from inside the APK, so the bundled geo databases are copied to private
 * storage. They are copied again after every app update.
 */
object GeoAssets {
    private const val TAG = "GeoAssets"
    private const val DIR = "geo"
    private val FILES = listOf("geoip.dat", "geosite.dat")

    /** Folder holding both files, or null if they are unavailable (then everything is proxied). */
    @Synchronized
    fun install(context: Context): String? = try {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val stamp = File(dir, ".installed")
        val version = context.packageManager
            .getPackageInfo(context.packageName, 0).lastUpdateTime.toString()

        val upToDate = stamp.exists() && stamp.readText() == version &&
            FILES.all { File(dir, it).length() > 0 }
        if (!upToDate) {
            stamp.delete()
            FILES.forEach { copy(context, it, dir) }
            stamp.writeText(version)
        }
        dir.absolutePath
    } catch (e: Exception) {
        Log.e(TAG, "Geo files unavailable; all traffic will use the proxy", e)
        null
    }

    private fun copy(context: Context, name: String, dir: File) {
        val temp = File(dir, "$name.tmp")
        context.assets.open("$DIR/$name").use { input ->
            temp.outputStream().use { input.copyTo(it) }
        }
        check(temp.renameTo(File(dir, name))) { "Could not install $name" }
    }
}
