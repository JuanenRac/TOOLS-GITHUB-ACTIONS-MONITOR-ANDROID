// TOOLS-GITHUB-ACTIONS-MONITOR-ANDROID - the home address over plain http is only asked on the Wi-Fi it was set up on.
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D). GPL-3.0-or-later.
//
// The address of home is a private one that any other network may also have, and plain http shows the token to whoever holds it there. So the request is not sent unless the phone is on a
// Wi-Fi it was on when the address was saved or the phone was paired. A name that cannot be read (no Wi-Fi, no location permission, location off) counts as another network.
package es.electrohobby3d.ghamonitor.core

import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

object HomeNetwork {
    /** What the phone says of the Wi-Fi it is on, as a name; null when it does not say. */
    fun wifiName(raw: String?): String? = raw?.removeSurrounding("\"")?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }

    /** True for an address whose requests are readable by whoever answers: plain http, other than to the phone itself. */
    fun needsBinding(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true)) return false
        val host = try {
            URI(url).host?.lowercase()
        } catch (e: URISyntaxException) {
            null
        } ?: return true
        return host != "localhost" && !host.startsWith("127.")
    }

    /** True when a request to the home address may go out. [own] are the Wi-Fi names kept for it and [current] the one the phone is on. */
    fun maySend(url: String, homeOnly: Boolean, own: Collection<String>, current: String?): Boolean =
        !homeOnly || !needsBinding(url) || (current != null && current in own)
}

/** The phone is not on a Wi-Fi of home: nothing was sent. */
class NotHomeNetworkException : IOException("not the home network")

/** Asks [allowed] before every request, so a change of network while the app runs counts at once. */
class HomeNetworkTransport(private val inner: Transport, private val allowed: () -> Boolean) : Transport {
    @Throws(IOException::class)
    override fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResult {
        if (!allowed()) throw NotHomeNetworkException()
        return inner.send(method, url, headers, body)
    }
}
