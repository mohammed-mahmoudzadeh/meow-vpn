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

    // Built by tools/geo/build_blocklist.sh. Without it the app works, but nothing is blocked.
    private const val BLOCKLIST = Blocklist.FILE

    /** Folder holding the geo databases (and the blocklist, if bundled), or null if they are unavailable (then everything is proxied). */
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
            if (context.assets.list(DIR)?.contains(BLOCKLIST) == true) {
                copy(context, BLOCKLIST, dir)
            } else {
                Log.w(TAG, "No $BLOCKLIST in this build: nothing will be blocked")
                File(dir, BLOCKLIST).delete()
            }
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
