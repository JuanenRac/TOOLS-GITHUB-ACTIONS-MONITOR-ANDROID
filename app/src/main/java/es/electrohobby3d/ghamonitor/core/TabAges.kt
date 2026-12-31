// TOOLS-GITHUB-ACTIONS-MONITOR-ANDROID - how old what each tab shows is.
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D). GPL-3.0-or-later.
package es.electrohobby3d.ghamonitor.core

/** When what each tab shows was read, and which tabs could not be read again since: an old list is never taken for the state of now. */
data class TabAges(val readAt: Map<Int, Long> = emptyMap(), val failed: Set<Int> = emptySet()) {
    /** A good read of [tab], made at [atSeconds]. */
    fun read(tab: Int, atSeconds: Long) = TabAges(readAt + (tab to atSeconds), failed - tab)

    /** The last read of [tab] did not work: what it shows stays marked until a good one. */
    fun failure(tab: Int) = copy(failed = failed + tab)

    /** True when [tab] was read [maxAgeSeconds] ago or more, so it is read again when it comes to the front. */
    fun expired(tab: Int, nowSeconds: Long, maxAgeSeconds: Long): Boolean = readAt[tab]?.let { nowSeconds - it >= maxAgeSeconds } ?: false

    /** True when what [tab] shows may not be so any more. */
    fun isOld(tab: Int, nowSeconds: Long, maxAgeSeconds: Long): Boolean = tab in failed || expired(tab, nowSeconds, maxAgeSeconds)
}
