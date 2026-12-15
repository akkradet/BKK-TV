package com.bkktv.app

import android.content.Context

/** SharedPreferences-backed settings, favorites and per-category channel order (keyed by channel url). */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("bkktv", Context.MODE_PRIVATE)

    var playlistUrl: String
        get() = p.getString("playlist", "").orEmpty()
        set(v) = p.edit().putString("playlist", v.trim()).apply()
    var epgUrl: String
        get() = p.getString("epg", "").orEmpty()
        set(v) = p.edit().putString("epg", v.trim()).apply()
    var lastChannel: String
        get() = p.getString("last", "").orEmpty()
        set(v) = p.edit().putString("last", v).apply()

    fun favorites(): Set<String> = p.getString("fav", "").orEmpty().lines().filter { it.isNotEmpty() }.toSet()
    fun saveFavorites(s: Set<String>) = p.edit().putString("fav", s.joinToString("\n")).apply()

    /** Top video height per channel key, one "height<TAB>key" per line. */
    fun heights(): Map<String, Int> = p.getString("heights", "").orEmpty().lines().mapNotNull { l ->
        val t = l.indexOf('\t'); l.substring(0, maxOf(t, 0)).toIntOrNull()?.let { l.substring(t + 1) to it }
    }.toMap()
    fun saveHeights(m: Map<String, Int>) = p.edit().putString("heights", m.entries.joinToString("\n") { "${it.value}\t${it.key}" }).apply()

    /** tvg-id and name per saved channel key, one "key<TAB>tvg-id<TAB>name" per line. */
    fun channelIds(): Map<String, ChannelId> = p.getString("ids", "").orEmpty().lines().mapNotNull { l ->
        val f = l.split('\t')
        if (f.size == 3) f[0] to ChannelId(f[1].ifEmpty { null }, f[2]) else null
    }.toMap()
    fun saveChannelIds(m: Map<String, ChannelId>) = p.edit().putString("ids", m.entries.joinToString("\n") { (k, v) ->
        listOf(k, v.tvgId.orEmpty(), v.name).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }).apply()

    /** Channel keys, newest first (the Recent tab). */
    fun recent(): List<String> = lines("recent")
    fun saveRecent(l: List<String>) = p.edit().putString("recent", l.joinToString("\n")).apply()
    fun hidden(): Set<String> = lines("hidden").toSet()
    fun saveHidden(s: Set<String>) = p.edit().putString("hidden", s.joinToString("\n")).apply()
    fun hiddenGroups(): Set<String> = lines("hidden_groups").toSet()
    fun saveHiddenGroups(s: Set<String>) = p.edit().putString("hidden_groups", s.joinToString("\n")).apply()
    private fun lines(key: String) = p.getString(key, "").orEmpty().lines().filter { it.isNotEmpty() }

    /** Open the app when the TV starts ([BootReceiver]). */
    var autostart: Boolean
        get() = p.getBoolean("autostart", false)
        set(v) = p.edit().putBoolean("autostart", v).apply()

    fun order(category: String): List<String> = p.getString("order_$category", "").orEmpty().lines().filter { it.isNotEmpty() }
    fun saveOrder(category: String, urls: List<String>) = p.edit().putString("order_$category", urls.joinToString("\n")).apply()
}
