package com.bkktv.app

/** Pure zap/order/favorites logic (M7), kept free of Android so it is unit tested. */

/** group-title categories in first-seen playlist order; they follow the All and Favorites tabs. */
fun groupsOf(channels: List<Channel>): List<String> = channels.mapNotNull { it.group }.distinct()

/** Channels of a tab: all, favorites only, or one [group]; keys in [order] first, the rest keep playlist order. */
fun orderedChannels(channels: List<Channel>, favorites: Set<String>, order: List<String>, favoritesOnly: Boolean, group: String? = null): List<Channel> {
    val base = when {
        favoritesOnly -> channels.filter { it.key in favorites }
        group != null -> channels.filter { it.group == group }
        else -> channels
    }
    val pos = order.withIndex().associate { it.value to it.index }
    return base.sortedBy { pos[it.key] ?: Int.MAX_VALUE } // stable sort
}

/** Next channel for [delta]; wraps around. A current channel not in [list] lands on first (+) or last (-) (L1). */
fun zapTarget(list: List<Channel>, currentKey: String?, delta: Int): Channel? {
    if (list.isEmpty()) return null
    val i = list.indexOfFirst { it.key == currentKey }
    return list[if (i < 0) (if (delta > 0) 0 else list.lastIndex) else Math.floorMod(i + delta, list.size)]
}

/** [keys] with [key] moved by [delta], or null when it cannot move. */
fun moved(keys: List<String>, key: String?, delta: Int): List<String>? {
    val i = keys.indexOf(key)
    val j = i + delta
    if (i < 0 || j !in keys.indices) return null
    return keys.toMutableList().apply { add(j, removeAt(i)) }
}

/** Channel typed on the number keys; numbers come from tvg-chno or playlist position. */
fun channelByNumber(channels: List<Channel>, n: Int): Channel? = channels.firstOrNull { it.number == n }

private val QUALITY_TAG = Regex("""(?i)(?<![a-z])(fhd|hd|sd)(?![a-z])|(?<!\d)(1080|720)[pi]?(?!\d)""")

/** FHD / HD / SD badge from a tag in the channel name ("ช่อง 3 HD", "Sport FHD", "News 720p"); null when untagged. */
fun qualityFromName(name: String): String? {
    val m = QUALITY_TAG.find(name) ?: return null
    return when ((m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase()) {
        "fhd", "1080" -> "FHD"
        "hd", "720" -> "HD"
        else -> "SD"
    }
}

/** Badge from a stream's top video height; null when unknown. */
fun qualityFromHeight(height: Int): String? = when {
    height >= 1080 -> "FHD"
    height >= 720 -> "HD"
    height > 0 -> "SD"
    else -> null
}

/** One badge per channel: the stream's measured top resolution once it has been played, else the name tag. */
fun qualityOf(ch: Channel, heights: Map<String, Int>): String? = qualityFromHeight(heights[ch.key] ?: 0) ?: qualityFromName(ch.name)

fun Set<String>.toggled(key: String): Set<String> = if (key in this) this - key else this + key
