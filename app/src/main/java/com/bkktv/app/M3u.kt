package com.bkktv.app

data class Channel(
    val number: Int,
    val name: String,
    val url: String,
    val logo: String? = null,
    val tvgId: String? = null,
    val group: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val licenseType: String? = null,
    val licenseKey: String? = null,
    /** Unique id for favorites/order/last-played; playlists often repeat a url, so duplicates get a "#n" suffix. */
    val key: String = url,
)

data class Playlist(val channels: List<Channel>, val epgUrls: List<String>)

private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

fun parseM3u(text: String): Playlist {
    val channels = ArrayList<Channel>()
    val seen = HashMap<String, Int>()
    val used = HashSet<String>()
    var epg = emptyList<String>()
    var attrs = emptyMap<String, String>()
    var name = ""
    var ua: String? = null
    var ref: String? = null
    var lType: String? = null
    var lKey: String? = null
    var hasInf = false
    for (raw in text.lineSequence()) {
        val line = raw.trim().removePrefix("\uFEFF")
        when {
            line.isEmpty() -> {}
            line.startsWith("#EXTM3U") -> {
                val a = attrMap(line)
                epg = (a["url-tvg"] ?: a["x-tvg-url"] ?: "").split(',').map { it.trim() }.filter(::isUrl)
            }
            line.startsWith("#EXTINF") -> {
                hasInf = true
                val comma = firstCommaOutsideQuotes(line) // L7 / N5: the name may itself contain quotes or x="y"
                attrs = attrMap(if (comma >= 0) line.substring(0, comma) else line)
                name = if (comma >= 0) line.substring(comma + 1).trim() else ""
            }
            line.startsWith("#KODIPROP:") -> {
                val (k, v) = line.removePrefix("#KODIPROP:").split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                if (k == "inputstream.adaptive.license_type") lType = v.trim()
                if (k == "inputstream.adaptive.license_key") lKey = v.trim()
            }
            line.startsWith("#EXTVLCOPT:") -> {
                val (k, v) = line.removePrefix("#EXTVLCOPT:").split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                when (k.lowercase()) {
                    "http-user-agent" -> ua = v
                    "http-referrer", "http-referer" -> ref = v
                }
            }
            line.startsWith("#") -> {}
            else -> {
                if (hasInf && isUrl(line)) { // S-5: http/https streams only
                    var dup = seen[line] ?: 0
                    var key = if (dup == 0) line else "$line#$dup"
                    while (!used.add(key)) key = "$line#${++dup}" // L6: a literal "#n" url cannot collide
                    seen[line] = dup + 1
                    channels += Channel(
                        number = attrs["tvg-chno"]?.toIntOrNull() ?: (channels.size + 1),
                        name = name.ifEmpty { attrs["tvg-name"] ?: line },
                        url = line,
                        logo = attrs["tvg-logo"]?.takeIf(::isUrl),
                        tvgId = attrs["tvg-id"]?.ifBlank { null },
                        group = attrs["group-title"]?.ifBlank { null },
                        userAgent = ua, referrer = ref, licenseType = lType, licenseKey = lKey,
                        key = key,
                    )
                }
                attrs = emptyMap(); name = ""; ua = null; ref = null; lType = null; lKey = null; hasInf = false
            }
        }
    }
    return Playlist(channels, epg)
}

private fun firstCommaOutsideQuotes(line: String): Int {
    var quoted = false
    line.forEachIndexed { i, c -> if (c == '"') quoted = !quoted else if (c == ',' && !quoted) return i }
    return -1
}

private fun attrMap(line: String) = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
