package com.bkktv.app

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

data class Programme(val start: Long, val stop: Long, val title: String)

class Epg(
    private val programmes: Map<String, List<Programme>>,
    private val idByName: Map<String, String>,
) {
    val programmeCount = programmes.values.sumOf { it.size }
    val nameCount = idByName.size

    /** Match by tvg-id first, then by channel display-name (case-insensitive). */
    fun current(ch: Channel, now: Long): Programme? {
        val id = ch.tvgId?.lowercase()?.takeIf { it in programmes } ?: idByName[ch.name.trim().lowercase()] ?: return null
        return programmes[id]?.firstOrNull { now >= it.start && now < it.stop }
    }

    /** L3: guides from several EPG urls; for a channel id or name both have, this (the earlier url) wins. */
    operator fun plus(other: Epg) = Epg(other.programmes + programmes, other.idByName + idByName)
}

/** L3: how many EPG urls of one playlist are fetched and merged. */
const val EPG_MAX_URLS = 5

private val TIME = Regex("""^(\d{8,14})\s*([+-]\d{4})?""")

/** XMLTV time "yyyyMMddHHmmss +0700" -> epoch millis; missing offset means UTC. */
fun parseXmltvTime(s: String): Long? {
    val m = TIME.find(s.trim()) ?: return null
    val d = m.groupValues[1].padEnd(14, '0')
    val y = d.substring(0, 4).toInt(); val mo = d.substring(4, 6).toInt(); val da = d.substring(6, 8).toInt()
    val sec = d.substring(8, 10).toLong() * 3600 + d.substring(10, 12).toLong() * 60 + d.substring(12, 14).toLong()
    val off = m.groupValues[2].let {
        if (it.isEmpty()) 0L else (if (it[0] == '-') -1 else 1) * (it.substring(1, 3).toLong() * 3600 + it.substring(3, 5).toLong() * 60)
    }
    return (daysFromCivil(y, mo, da) * 86400 + sec - off) * 1000
}

private fun daysFromCivil(year: Int, m: Int, d: Int): Long {
    val y = if (m <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468
}

const val PROLOG_MAX_BYTES = 64 * 1024
// R3-2: worst case retained is about 15.4M chars (programmes 50k x (128 title + 128 key), names 10k x (128 + 128)),
// so about 31 MB at 2 bytes/char plus about 12 MB of object overhead.
const val EPG_TEXT_MAX = 128
const val EPG_MAX_PROGRAMMES = 50_000
const val EPG_MAX_NAMES = 10_000
const val EPG_ID_MAX = 128 // R2-1: longer channel ids are skipped
const val EPG_TAG_MAX = 64 * 1024 // R4-2: longest run from '<' to '>' (a tag with its attributes)
const val EPG_PENDING_MAX = 10_000 // R5-1: programmes held until a later <channel> may claim them by display-name

/**
 * R4-2: refuses a tag longer than [max] bytes before the parser builds it, so one huge attribute cannot use up memory
 * (the byte cap alone allowed 150 MB). '<' and '>' are single bytes in UTF-8 and never occur inside a multi-byte
 * character; UTF-16 is already refused by [prologIsSafe].
 */
class TagLengthGuard(input: InputStream, private val max: Int = EPG_TAG_MAX) : FilterInputStream(input) {
    private var inTag = false
    private var len = 0
    private fun see(b: Int) {
        when (b) {
            '<'.code -> { inTag = true; len = 0 }
            '>'.code -> inTag = false
            else -> if (inTag && ++len > max) throw IOException("XMLTV tag longer than ${max / 1024} KB")
        }
    }
    override fun read(): Int = super.read().also { if (it >= 0) see(it) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> for (i in off until off + n) see(b[i].toInt() and 0xff) }
    override fun skip(n: Long): Long = if (n <= 0) 0 else maxOf(read(ByteArray(minOf(n, 8192L).toInt())), 0).toLong() // read, so skipped bytes are checked too
    override fun markSupported() = false
}

/**
 * S-3: true when the prolog (everything before the root element) declares no entity.
 * A DOCTYPE without entities is fine. A prolog that does not end inside [head] is refused,
 * so an entity cannot hide past the window; NUL bytes (UTF-16/32) are refused rather than mis-scanned.
 */
fun prologIsSafe(head: String): Boolean {
    if ('\u0000' in head) return false
    var i = 0
    var doctype = false
    var depth = 0
    while (i < head.length) {
        val c = head[i]
        when {
            head.startsWith("<!--", i) -> i = head.indexOf("-->", i + 4).takeIf { it >= 0 }?.plus(3) ?: return false
            head.startsWith("<?", i) -> i = head.indexOf("?>", i + 2).takeIf { it >= 0 }?.plus(2) ?: return false
            head.startsWith("<!ENTITY", i) -> return false
            head.startsWith("<!DOCTYPE", i) && !doctype -> { doctype = true; i += 9 }
            doctype && (c == '"' || c == '\'') -> i = head.indexOf(c, i + 1).takeIf { it >= 0 }?.plus(1) ?: return false
            doctype && c == '[' -> { depth++; i++ }
            doctype && c == ']' -> { depth--; i++ }
            doctype && c == '>' && depth == 0 -> { doctype = false; i++ }
            !doctype && c == '<' -> return true // root element
            else -> i++
        }
    }
    return false
}

/**
 * Streams the XMLTV document; keeps only programmes overlapping [minStop, maxStart].
 * A programme without `stop` lasts until the next programme of its channel (L4).
 * R4-2: with [wantedIds] (lower-case tvg-ids) or [wantedNames] (lower-case display names), only those channels are
 * kept, so the caps count kept entries only. A name match maps the `<channel>` id. XMLTV puts channels before
 * programmes; R5-1: for files that do not, up to [EPG_PENDING_MAX] programmes of not-yet-known channels are held and
 * kept at the end if a later `<channel>` name matched.
 */
fun parseXmltv(
    input: InputStream,
    minStop: Long = Long.MIN_VALUE,
    maxStart: Long = Long.MAX_VALUE,
    maxProgrammes: Int = EPG_MAX_PROGRAMMES,
    maxNames: Int = EPG_MAX_NAMES,
    wantedIds: Set<String>? = null,
    wantedNames: Set<String>? = null,
): Epg {
    val filter = wantedIds != null || wantedNames != null
    val nameIds = HashSet<String>() // R5-1: ids mapped from wanted names, kept apart so wantedIds is never copied; bounded by EPG_MAX_NAMES
    val b = BufferedInputStream(input)
    b.mark(PROLOG_MAX_BYTES)
    val head = ByteArray(PROLOG_MAX_BYTES)
    var n = 0
    while (n < head.size) { val r = b.read(head, n, head.size - n); if (r < 0) break; n += r }
    b.reset()
    if (!prologIsSafe(String(head, 0, n, Charsets.ISO_8859_1))) throw SAXException("XMLTV refused: entity declaration or prolog over 64 KB")

    val progs = HashMap<String, MutableList<Programme>>()
    val pending = ArrayList<Pair<String, Programme>>()
    val names = HashMap<String, String>()
    var count = 0
    val h = object : DefaultHandler() {
        var chId = ""; var progId = ""; var start = 0L; var stop = 0L; var title: String? = null
        var inName = false; var inTitle = false; var inProg = false
        val text = StringBuilder()
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader("")) // no external DTD/entities
        override fun startElement(uri: String?, local: String?, q: String, a: Attributes) {
            when (q) {
                "channel" -> chId = a.getValue("id")?.takeIf { it.length <= EPG_ID_MAX }?.lowercase().orEmpty()
                "display-name" -> { inName = true; text.setLength(0) }
                "programme" -> {
                    inProg = true; title = null
                    progId = a.getValue("channel")?.takeIf { it.length <= EPG_ID_MAX }?.lowercase().orEmpty()
                    start = parseXmltvTime(a.getValue("start").orEmpty()) ?: 0L
                    stop = parseXmltvTime(a.getValue("stop").orEmpty()) ?: 0L // 0 = unknown, inferred after sorting
                }
                "title" -> if (inProg && title == null) { inTitle = true; text.setLength(0) }
            }
        }
        override fun characters(ch: CharArray, s: Int, l: Int) {
            if ((inName || inTitle) && text.length < EPG_TEXT_MAX) text.append(ch, s, minOf(l, EPG_TEXT_MAX - text.length))
        }
        override fun endElement(uri: String?, local: String?, q: String) {
            when (q) {
                "display-name" -> {
                    val k = text.toString().trim().lowercase()
                    val wanted = !filter || wantedNames?.contains(k) == true
                    if (inName && wanted && chId.isNotEmpty() && names.size < maxNames && k !in names) { names[k] = chId; nameIds += chId }
                    inName = false
                }
                "title" -> if (inTitle) { title = text.toString().trim(); inTitle = false }
                "programme" -> {
                    val known = stop > start && stop >= minStop
                    if (start > 0 && (stop == 0L || known) && start <= maxStart && progId.isNotEmpty() && count < maxProgrammes) {
                        val p = Programme(start, stop, title.orEmpty())
                        if (!filter || wantedIds?.contains(progId) == true || progId in nameIds) { progs.getOrPut(progId) { ArrayList() } += p; count++ }
                        else if (wantedNames != null && pending.size < EPG_PENDING_MAX) pending += progId to p
                    }
                    inProg = false
                }
            }
        }
    }
    val f = SAXParserFactory.newInstance()
    for (feature in listOf("http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities")) {
        runCatching { f.setFeature(feature, false) } // not every parser knows these; resolveEntity above is the fallback
    }
    f.newSAXParser().parse(TagLengthGuard(b), h)
    for ((id, p) in pending) if (id in nameIds && count < maxProgrammes) { progs.getOrPut(id) { ArrayList() } += p; count++ }
    val out = progs.mapValues { (_, l) ->
        l.sortBy { it.start }
        l.mapIndexedNotNull { i, p ->
            val stop = if (p.stop != 0L) p.stop else l.getOrNull(i + 1)?.start ?: return@mapIndexedNotNull null
            p.copy(stop = stop).takeIf { stop > p.start && stop >= minStop }
        }
    }
    return Epg(out, names)
}
