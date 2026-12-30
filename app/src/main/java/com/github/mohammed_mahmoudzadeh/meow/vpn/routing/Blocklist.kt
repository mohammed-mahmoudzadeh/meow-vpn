package com.github.mohammed_mahmoudzadeh.meow.vpn.routing

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Blocks the domains listed in nsfw.dat, for this phone and for LAN clients. */
object Blocklist {
    const val FILE = "nsfw.dat"

    /** The routing rule, or null if this build has no blocklist. It must precede the other rules. */
    fun rule(geoDir: String, outboundTag: String): JSONObject? {
        if (!File(geoDir, FILE).exists()) return null
        return JSONObject()
            .put("inboundTag", JSONArray().put("socks-in").put("socks-lan"))
            .put("domain", JSONArray().put("ext:$FILE:nsfw"))
            .put("outboundTag", outboundTag)
    }
}
