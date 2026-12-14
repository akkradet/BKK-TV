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
    /** Extra request headers from the Kodi-style `url|Name=value&Name2=value2` suffix. */
    val headers: Map<String, String> = emptyMap(),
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
                val pipe = line.indexOf('|')
                val url = if (pipe >= 0) line.substring(0, pipe).trim() else line
                if (hasInf && isUrl(url)) { // S-5: http/https streams only
                    val piped = if (pipe >= 0) pipeHeaders(line.substring(pipe + 1)) else NO_PIPE
                    var dup = seen[url] ?: 0
                    var key = if (dup == 0) url else "$url#$dup"
                    while (!used.add(key)) key = "$url#${++dup}" // L6: a literal "#n" url cannot collide
                    seen[url] = dup + 1
                    channels += Channel(
                        number = attrs["tvg-chno"]?.toIntOrNull() ?: (channels.size + 1),
                        name = name.ifEmpty { attrs["tvg-name"] ?: url },
                        url = url,
                        logo = attrs["tvg-logo"]?.takeIf(::isUrl),
                        tvgId = attrs["tvg-id"]?.ifBlank { null },
                        group = attrs["group-title"]?.ifBlank { null },
                        // the url's own |User-Agent= / |Referer= win over #EXTVLCOPT
                        userAgent = piped.ua ?: ua, referrer = piped.ref ?: ref, licenseType = lType, licenseKey = lKey,
                        headers = piped.other,
                        key = key,
                    )
                }
                attrs = emptyMap(); name = ""; ua = null; ref = null; lType = null; lKey = null; hasInf = false
            }
        }
    }
    return Playlist(channels, epg)
}

private class Piped(val ua: String?, val ref: String?, val other: Map<String, String>)

private val NO_PIPE = Piped(null, null, emptyMap())

private val HEADER_NAME = Regex("[A-Za-z0-9-]+")

/** `Name=value&Name2=value2` after the `|`; values are url-encoded. Names must be header tokens and values single-line (no header injection). */
private fun pipeHeaders(spec: String): Piped {
    var ua: String? = null
    var ref: String? = null
    val other = LinkedHashMap<String, String>()
    for (pair in spec.split('&')) {
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val name = pair.substring(0, eq).trim()
        val value = runCatching { java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1)).trim()
        if (!HEADER_NAME.matches(name) || value.isEmpty() || value.any { it == '\r' || it == '\n' || it == '\u0000' }) continue
        when (name.lowercase()) {
            "user-agent" -> ua = value
            "referer", "referrer" -> ref = value
            else -> other[name] = value
        }
    }
    return Piped(ua, ref, other)
}

private fun firstCommaOutsideQuotes(line: String): Int {
    var quoted = false
    line.forEachIndexed { i, c -> if (c == '"') quoted = !quoted else if (c == ',' && !quoted) return i }
    return -1
}

private fun attrMap(line: String) = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
