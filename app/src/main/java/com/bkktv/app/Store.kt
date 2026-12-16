package com.bkktv.app

import android.content.Context
import java.security.SecureRandom

/**
 * SharedPreferences-backed settings. Each playlist keeps its urls under its [profileKey]; everything about channels
 * (favorites, order, recent, hidden, locks, reminders, badges) is shared by all the playlists, which show as one list,
 * under the bare names playlist 0 always used. Autostart and the PIN are app-wide.
 */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("bkktv", Context.MODE_PRIVATE)

    fun profiles(): List<Profile> = parseProfiles(p.getString("profiles", "").orEmpty())
    fun saveProfiles(l: List<Profile>) = p.edit().putString("profiles", formatProfiles(l)).apply()
    fun playlistUrlOf(id: Int): String = p.getString(profileKey(id, "playlist"), "").orEmpty()
    fun setPlaylistUrl(id: Int, v: String) = p.edit().putString(profileKey(id, "playlist"), v.trim()).apply()
    fun epgUrlOf(id: Int): String = p.getString(profileKey(id, "epg"), "").orEmpty()
    fun setEpgUrl(id: Int, v: String) = p.edit().putString(profileKey(id, "epg"), v.trim()).apply()

    /** Drops playlist [id]'s urls (its channels' entries in the shared lists are the caller's to drop). */
    fun deleteProfileData(id: Int) {
        val gone: (String) -> Boolean = if (id == 0) { key -> key == "playlist" || key == "epg" } else { key -> key.startsWith(profileKey(id, "")) }
        p.edit().apply { p.all.keys.filter(gone).forEach { remove(it) } }.apply()
    }

    /** Once: playlists 1, 2… move their channel lists into the shared ones ([mergedProfilePrefs]). */
    fun migrateToMerged() {
        if (p.getBoolean("merged", false)) return
        val (put, drop) = mergedProfilePrefs(p.all, profiles())
        p.edit().apply {
            drop.forEach { remove(it) }
            put.forEach { (k, v) -> putString(k, v) }
            remove("active")
            putBoolean("merged", true)
        }.commit()
    }

    var lastChannel: String
        get() = p.getString("last", "").orEmpty()
        set(v) = p.edit().putString("last", v).apply()

    fun favorites(): Set<String> = lines("fav").toSet()
    fun saveFavorites(s: Set<String>) = putLines("fav", s)

    /** Top video height per channel key, one "height<TAB>key" per line. */
    fun heights(): Map<String, Int> = lines("heights").mapNotNull { l ->
        val t = l.indexOf('\t'); l.substring(0, maxOf(t, 0)).toIntOrNull()?.let { l.substring(t + 1) to it }
    }.toMap()
    fun saveHeights(m: Map<String, Int>) = putLines("heights", m.entries.map { "${it.value}\t${it.key}" })

    /** tvg-id and name per saved channel key, one "key<TAB>tvg-id<TAB>name" per line. */
    fun channelIds(): Map<String, ChannelId> = lines("ids").mapNotNull { l ->
        val f = l.split('\t')
        if (f.size == 3) f[0] to ChannelId(f[1].ifEmpty { null }, f[2]) else null
    }.toMap()
    fun saveChannelIds(m: Map<String, ChannelId>) = putLines("ids", m.entries.map { (key, v) -> fields(key, v.tvgId.orEmpty(), v.name) })

    /** Channel keys, newest first (the Recent tab). */
    fun recent(): List<String> = lines("recent")
    fun saveRecent(l: List<String>) = putLines("recent", l)
    fun hidden(): Set<String> = lines("hidden").toSet()
    fun saveHidden(s: Set<String>) = putLines("hidden", s)
    fun hiddenGroups(): Set<String> = lines("hidden_groups").toSet()
    fun saveHiddenGroups(s: Set<String>) = putLines("hidden_groups", s)
    fun lockedGroups(): Set<String> = lines("locked_groups").toSet()
    fun saveLockedGroups(s: Set<String>) = putLines("locked_groups", s)
    fun reminders(): List<Reminder> = parseReminders(lines("reminders"))
    fun saveReminders(l: List<Reminder>) = putLines("reminders", formatReminders(l))

    /** Picture fit per channel key, one "mode<TAB>key" per line ([ASPECT_FIT], [ASPECT_ZOOM], [ASPECT_STRETCH]). */
    fun aspects(): Map<String, Int> = lines("aspect").mapNotNull { l -> l.substringBefore('\t').toIntOrNull()?.let { l.substringAfter('\t') to it } }.toMap()
    fun saveAspects(m: Map<String, Int>) = putLines("aspect", m.entries.map { "${it.value}\t${it.key}" })

    /** Every preference for a backup; the PIN is left out ([backupPrefs]). */
    fun exportAll(): Map<String, *> = backupPrefs(p.all)

    /** Replaces every preference with [m] (a decoded backup), keeping this device's PIN ([restoredPrefs]). */
    fun importAll(m: Map<String, Any>) {
        val e = p.edit().clear()
        for ((k, v) in restoredPrefs(m, p.all)) when (v) {
            is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
            is Boolean -> e.putBoolean(k, v); is Float -> e.putFloat(k, v)
        }
        e.commit()
    }

    fun order(category: String): List<String> = lines("order_$category")
    fun saveOrder(category: String, urls: List<String>) = putLines("order_$category", urls)

    private fun lines(key: String) = p.getString(key, "").orEmpty().lines().filter { it.isNotEmpty() }
    private fun putLines(key: String, l: Collection<String>) = p.edit().putString(key, l.joinToString("\n")).apply()

    /** [DNS_SYSTEM], [DNS_CLOUDFLARE] or [DNS_GOOGLE]; app-wide. */
    var dnsMode: Int
        get() = p.getInt("dns", DNS_SYSTEM)
        set(v) = p.edit().putInt("dns", v).apply()

    /** [DECODER_HW] or [DECODER_SW]; app-wide. */
    var decoder: Int
        get() = p.getInt("decoder", DECODER_HW)
        set(v) = p.edit().putInt("decoder", v).apply()

    /** [BUFFER_SHORT], [BUFFER_NORMAL] or [BUFFER_LONG]; app-wide. */
    var buffer: Int
        get() = p.getInt("buffer", BUFFER_NORMAL)
        set(v) = p.edit().putInt("buffer", v).apply()

    /** Switch the TV's refresh rate to suit each channel's frame rate. */
    var afr: Boolean
        get() = p.getBoolean("afr", false)
        set(v) = p.edit().putBoolean("afr", v).apply()

    /** Open the app when the TV starts ([BootReceiver]). */
    var autostart: Boolean
        get() = p.getBoolean("autostart", false)
        set(v) = p.edit().putBoolean("autostart", v).apply()

    val hasPin get() = p.getString("pin_hash", "").orEmpty().isNotEmpty()
    fun checkPin(pin: String) = hasPin && pinHash(pin, p.getString("pin_salt", "").orEmpty()) == p.getString("pin_hash", "")

    /** Sets the 4-digit PIN, or removes it (and the Settings lock) with null. Stored salted and hashed. */
    fun setPin(pin: String?) {
        if (pin == null) { p.edit().remove("pin_hash").remove("pin_salt").putBoolean("lock_settings", false).apply(); return }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        p.edit().putString("pin_salt", salt).putString("pin_hash", pinHash(pin, salt)).apply()
    }

    /** Settings (and with it the playlist URLs and the hidden list) asks for the PIN. */
    var lockSettings: Boolean
        get() = hasPin && p.getBoolean("lock_settings", false)
        set(v) = p.edit().putBoolean("lock_settings", v).apply()
}
