// TOOLS-GITHUB-ACTIONS-MONITOR-ANDROID - which addresses need the local network permission of Android.
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D). GPL-3.0-or-later.
package es.electrohobby3d.ghamonitor.core

import java.net.URI
import java.net.URISyntaxException

object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** The first Android level (17) that blocks the local network until the person allows it. */
    const val FIRST_SDK = 37

    /** True for an address on the local network: a private or link-local IPv4 literal or a .local name. The phone itself (localhost, 127/8) needs nothing. */
    fun isLocal(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase()
        } catch (e: URISyntaxException) {
            null
        } ?: return false
        if (host.endsWith(".local")) return true
        val n = host.split(".").map { it.toIntOrNull() ?: return false }
        if (n.size != 4 || n.any { it !in 0..255 }) return false
        return n[0] == 10 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] in 16..31) || (n[0] == 169 && n[1] == 254)
    }

    /** True when a connection to [url] would be blocked: the phone is new enough, the address is local and the permission is not given. */
    fun blocks(url: String, sdk: Int, granted: Boolean): Boolean = sdk >= FIRST_SDK && !granted && isLocal(url)
}
