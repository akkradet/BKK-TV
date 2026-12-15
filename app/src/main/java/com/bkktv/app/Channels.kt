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

/** Seconds to wait before each automatic reconnect; after the last one the user retries with OK. */
private val RETRY_DELAYS_S = longArrayOf(1, 2, 4, 8, 15, 30, 30, 30)
val RETRY_ATTEMPTS = RETRY_DELAYS_S.size

/** Delay before reconnect [attempt] (1-based), or null when automatic retries are used up. */
fun retryDelayMs(attempt: Int): Long? = RETRY_DELAYS_S.getOrNull(attempt - 1)?.times(1000)

/**
 * Media3 error codes below 4000 are network, timeout and manifest-parsing failures, which a live stream recovers from.
 * Decoder (4xxx), audio sink (5xxx), DRM (6xxx) and video-processing (7xxx) errors repeat on every attempt, so they are not retried.
 */
fun isRetryable(errorCode: Int): Boolean = errorCode < 4000 && errorCode !in NOT_RETRYABLE

/** Q6-8: below 4000 but the same on every attempt: an unsupported container or manifest, a wrong content type. */
private val NOT_RETRYABLE = setOf(2003, 3003, 3004)

/** Q6-7: the reconnect count starts over only when the stream's last unbroken run of playing lasted over 30 s. */
fun attemptsAfterError(attempts: Int, lastRunMs: Long): Int = if (lastRunMs > 30_000) 0 else attempts

/**
 * The channel in a refreshed playlist that stands for [old]: same key, else same tvg-id, else same name.
 * A playlist with a fresh token in each url changes every key, so the fallbacks keep the current channel playing.
 */
fun sameChannel(channels: List<Channel>, old: Channel): Channel? =
    channels.firstOrNull { it.key == old.key }
        ?: old.tvgId?.let { id -> channels.firstOrNull { it.tvgId.equals(id, ignoreCase = true) } }
        ?: channels.firstOrNull { it.name.trim().equals(old.name.trim(), ignoreCase = true) }

/** [key] without its url query (often a ?token= the provider rotates); a "#n" duplicate suffix after it is kept. */
fun stableKey(key: String): String {
    val q = key.indexOf('?')
    if (q < 0) return key
    val f = key.indexOf('#', q)
    return key.substring(0, q) + if (f < 0) "" else key.substring(f)
}

/** What a saved channel key stood for, kept so the key can be found again when its whole url changes. */
data class ChannelId(val tvgId: String?, val name: String)

private fun sameIdentity(ch: Channel, id: ChannelId): Boolean =
    if (ch.tvgId != null && id.tvgId != null) ch.tvgId.equals(id.tvgId, ignoreCase = true)
    else ch.name.trim().equals(id.name.trim(), ignoreCase = true)

/**
 * Saved channel keys (favorites, order, badges, last channel) that a reloaded playlist no longer has, mapped to the
 * one channel that stands for each: the key without its query (a new ?token=), else, through [ids], the same tvg-id,
 * else the same name (a token in the path). Keys with no match, or several, are left out.
 */
fun migratedKeys(saved: Collection<String>, channels: List<Channel>, ids: Map<String, ChannelId> = emptyMap()): Map<String, String> {
    val present = channels.mapTo(HashSet()) { it.key }
    val byStable = channels.groupBy { stableKey(it.key) }
    val byTvgId by lazy { channels.filter { it.tvgId != null }.groupBy { it.tvgId!!.lowercase() } }
    val byName by lazy { channels.groupBy { it.name.trim().lowercase() } }
    val out = HashMap<String, String>()
    for (k in saved) {
        if (k in present) continue
        val id = ids[k]
        // Q6-6: a channel removed from a shared path must not hand its key to the sibling left there
        val ch = byStable[stableKey(k)]?.singleOrNull()?.takeIf { id == null || sameIdentity(it, id) }
            ?: id?.tvgId?.let { byTvgId[it.lowercase()]?.singleOrNull() }
            ?: id?.let { byName[it.name.trim().lowercase()]?.singleOrNull() }
        if (ch != null) out[k] = ch.key
    }
    return out
}

const val TAB_ALL = 0
const val TAB_FAV = 1
const val TAB_RECENT = 2
const val TAB_GROUPS = 3 // group-title tabs start here
const val RECENT_MAX = 20

/** Channels shown anywhere in the app: hidden channels and the channels of hidden groups are left out. */
fun visibleChannels(channels: List<Channel>, hidden: Set<String>, hiddenGroups: Set<String>): List<Channel> =
    if (hidden.isEmpty() && hiddenGroups.isEmpty()) channels
    else channels.filter { it.key !in hidden && (it.group == null || it.group !in hiddenGroups) }

/** [recent] keys, newest first, as channels; keys the playlist no longer has are skipped. */
fun recentChannels(channels: List<Channel>, recent: List<String>): List<Channel> {
    val byKey = channels.associateBy { it.key }
    return recent.mapNotNull { byKey[it] }
}

/** [key] moved to the front of [recent], keeping at most [max]. */
fun pushRecent(recent: List<String>, key: String, max: Int = RECENT_MAX): List<String> = (listOf(key) + recent.filter { it != key }).take(max)

/** Channels whose name contains [query] (any case), or whose number is [query]. */
fun searchChannels(channels: List<Channel>, query: String): List<Channel> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val n = q.toIntOrNull()
    return channels.filter { (n != null && it.number == n) || it.name.contains(q, ignoreCase = true) }
}
