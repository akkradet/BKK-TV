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
fun sameChannel(channels: List<Channel>, old: Channel): Channel? {
    val src = sourceOf(old.key)
    val mine = channels.filter { sourceOf(it.key) == src } // Q8-2: never another playlist's copy of it (another provider)
    return mine.firstOrNull { it.key == old.key }
        ?: old.tvgId?.let { id -> mine.firstOrNull { it.tvgId.equals(id, ignoreCase = true) } }
        ?: mine.firstOrNull { it.name.trim().equals(old.name.trim(), ignoreCase = true) }
}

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
 * else the same name (a token in the path). Keys with no match, or several, are left out. Q8-1: a key is only
 * matched within its own playlist, and a key whose playlist is not in [channels] (off, or failed to load) is kept.
 */
fun migratedKeys(saved: Collection<String>, channels: List<Channel>, ids: Map<String, ChannelId> = emptyMap()): Map<String, String> {
    class Index(chs: List<Channel>) {
        val byStable = chs.groupBy { stableKey(it.key) }
        val byTvgId by lazy { chs.filter { it.tvgId != null }.groupBy { it.tvgId!!.lowercase() } }
        val byName by lazy { chs.groupBy { it.name.trim().lowercase() } }
    }
    val present = channels.mapTo(HashSet()) { it.key }
    val bySource = channels.groupBy { sourceOf(it.key) }.mapValues { Index(it.value) }
    val out = HashMap<String, String>()
    for (k in saved) {
        if (k in present) continue
        val ix = bySource[sourceOf(k)] ?: continue
        val id = ids[k]
        // Q6-6: a channel removed from a shared path must not hand its key to the sibling left there
        val ch = ix.byStable[stableKey(k)]?.singleOrNull()?.takeIf { id == null || sameIdentity(it, id) }
            ?: id?.tvgId?.let { ix.byTvgId[it.lowercase()]?.singleOrNull() }
            ?: id?.let { ix.byName[it.name.trim().lowercase()]?.singleOrNull() }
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

/** One saved playlist; [name] may be empty, then the UI names it after the playlist's host. Off playlists are not loaded. */
data class Profile(val id: Int, val name: String, val enabled: Boolean = true)

/** The preference key [name] of playlist [id]; playlist 0 uses the bare name (data from before several playlists). */
fun profileKey(id: Int, name: String) = if (id == 0) name else "p$id.$name"

/** "id<TAB>name<TAB>on|off" lines to profiles, by id; nothing saved yet means the one original playlist, 0. */
fun parseProfiles(s: String): List<Profile> {
    val l = s.lines().mapNotNull { line ->
        val f = line.split('\t')
        val id = f[0].toIntOrNull() ?: return@mapNotNull null
        Profile(id, f.getOrElse(1) { "" }, f.getOrNull(2) != "off")
    }.distinctBy { it.id }.sortedBy { it.id }
    return l.ifEmpty { listOf(Profile(0, "")) }
}

fun formatProfiles(l: List<Profile>) = l.joinToString("\n") { fields(it.id.toString(), it.name, if (it.enabled) "on" else "off") }

/*
 * All the playlists that are on show as one channel list. A channel key or group from playlist 0 is the bare url or
 * group-title, as before there were several playlists, so its favorites, order, hidden channels and locks stay valid;
 * another playlist's are prefixed with "<id><US>", so the same url or group in two playlists stays two.
 */
private const val SOURCE_SEP = '\u001F'

/** [raw] (a channel key or a group-title) as it is known in the merged list. */
fun sourceKey(source: Int, raw: String) = if (source == 0) raw else "$source$SOURCE_SEP$raw"

/** The playlist a merged channel key or group comes from. */
fun sourceOf(key: String): Int {
    val i = key.indexOf(SOURCE_SEP)
    return if (i <= 0) 0 else key.substring(0, i).toIntOrNull() ?: 0
}

/** A merged key or group without its playlist prefix. */
fun rawOf(key: String): String {
    val i = key.indexOf(SOURCE_SEP)
    return if (i <= 0 || key.substring(0, i).toIntOrNull() == null) key else key.substring(i + 1)
}

/** [pl]'s channels with keys and groups in [source]'s namespace. */
fun fromSource(source: Int, pl: Playlist): Playlist =
    if (source == 0) pl else pl.copy(channels = pl.channels.map { it.copy(key = sourceKey(source, it.key), group = it.group?.let { g -> sourceKey(source, g) }) })

/**
 * One channel list from several playlists (already [fromSource]), in the order given. With more than one, numbers run
 * 1..n across them all, so the number keys reach every channel; one playlist keeps its own numbers.
 */
fun mergePlaylists(parts: List<Playlist>): Playlist {
    if (parts.size == 1) return parts[0]
    val chs = parts.flatMap { it.channels }.mapIndexed { i, ch -> ch.copy(number = i + 1) }
    return Playlist(chs, parts.flatMap { it.epgUrls }.distinct())
}

/**
 * Guide links of several playlists, at most [max]: each playlist's first link comes before any playlist's second
 * (Q8-12), so a later playlist is not left without a guide because an earlier one names many.
 */
fun epgUrlsFor(perPlaylist: List<List<String>>, max: Int): List<String> {
    val out = LinkedHashSet<String>()
    var i = 0
    while (out.size < max && perPlaylist.any { i < it.size }) {
        for (l in perPlaylist) { if (out.size >= max) break; l.getOrNull(i)?.let(out::add) }
        i++
    }
    return out.toList()
}

/** A group's name on screen: with several playlists on, the playlist's name in front ("Sport: Football"). */
fun formatGroupLabel(group: String, several: Boolean, playlistName: (Int) -> String): String =
    if (several) playlistName(sourceOf(group)) + ": " + rawOf(group) else rawOf(group)

fun nextProfileId(l: List<Profile>) = (l.maxOfOrNull { it.id } ?: 0) + 1

/** Tab-separated fields; tabs and newlines inside a field become spaces. */
fun fields(vararg f: String) = f.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }

/** A programme the user asked to be told about: the channel key, its start and what to show in the reminder. */
data class Reminder(val key: String, val start: Long, val title: String, val channel: String)

fun parseReminders(lines: List<String>): List<Reminder> = lines.mapNotNull { l ->
    val f = l.split('\t')
    val start = f.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
    if (f.size == 4) Reminder(f[1], start, f[2], f[3]) else null
}

fun formatReminders(l: List<Reminder>) = l.map { fields(it.start.toString(), it.key, it.title, it.channel) }

const val REMINDER_LEAD_MS = 60_000L // shown a minute before the start
const val REMINDER_LATE_MS = 10 * 60_000L // and still up to 10 minutes after it, e.g. if the app was opened late

/** The reminders to show at [now]: from a minute before the start to 10 minutes after it. */
fun dueReminders(l: List<Reminder>, now: Long) = l.filter { now >= it.start - REMINDER_LEAD_MS && now < it.start + REMINDER_LATE_MS }

/** Reminders not yet too late to show. */
fun liveReminders(l: List<Reminder>, now: Long) = l.filter { now < it.start + REMINDER_LATE_MS }

/** A reminder for ([key], [start]) is added, or removed if there was one. */
fun toggledReminder(l: List<Reminder>, r: Reminder): List<Reminder> =
    if (l.any { it.key == r.key && it.start == r.start }) l.filterNot { it.key == r.key && it.start == r.start } else (l + r).sortedBy { it.start }

fun isPin(s: String) = s.length == 4 && s.all { it in '0'..'9' }

/** SHA-256 of salt and PIN, hex. A 4-digit PIN is a lock for children, not a secret: hashing keeps it out of plain prefs. */
fun pinHash(pin: String, salt: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

/** Per-channel lists that each playlist used to keep under its own [profileKey]; now one shared list each. */
private val MERGED_LISTS = listOf("fav", "recent", "hidden", "hidden_groups", "locked_groups")

/**
 * The preference changes that move playlists 1, 2… from their own channel lists to the shared ones (playlist 0's
 * stay as they are): favorites, recent, hidden channels and groups, group locks and channel order are carried over
 * with [sourceKey]s; badges, picture sizes, reminders and the last channel of those playlists are dropped. Their
 * urls stay. S8-1: only the playlist that was in use stays on, so a playlist that sat behind a PIN-locked Settings
 * does not join the channel list by itself. Returns the strings to write and the keys to remove.
 */
fun mergedProfilePrefs(all: Map<String, *>, profiles: List<Profile>): Pair<Map<String, String>, Set<String>> {
    fun lines(k: String) = (all[k] as? String).orEmpty().lines().filter { it.isNotEmpty() }
    val out = LinkedHashMap<String, MutableList<String>>()
    fun add(k: String, l: List<String>) { if (l.isNotEmpty()) out.getOrPut(k) { lines(k).toMutableList() }.addAll(l) }
    val remove = HashSet<String>()
    for (pr in profiles) {
        val id = pr.id
        if (id == 0) continue
        for (n in MERGED_LISTS) add(n, lines(profileKey(id, n)).map { sourceKey(id, it) })
        val orderPrefix = profileKey(id, "order_")
        for (k in all.keys.filter { it.startsWith(orderPrefix) }) {
            val cat = k.removePrefix(orderPrefix) // all, fav or g:<group>
            add("order_" + if (cat.startsWith("g:")) "g:" + sourceKey(id, cat.removePrefix("g:")) else cat, lines(k).map { sourceKey(id, it) })
        }
        val keep = setOf(profileKey(id, "playlist"), profileKey(id, "epg"))
        remove += all.keys.filter { it.startsWith(profileKey(id, "")) && it !in keep }
    }
    val put = out.mapValuesTo(LinkedHashMap()) { (_, l) -> l.distinct().joinToString("\n") }
    if (profiles.size > 1) {
        val active = (all["active"] as? Int)?.takeIf { a -> profiles.any { it.id == a } } ?: profiles.first().id
        put["profiles"] = formatProfiles(profiles.map { it.copy(enabled = it.id == active) })
    }
    return put to remove
}
