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

    fun order(category: String): List<String> = p.getString("order_$category", "").orEmpty().lines().filter { it.isNotEmpty() }
    fun saveOrder(category: String, urls: List<String>) = p.edit().putString("order_$category", urls.joinToString("\n")).apply()
}
