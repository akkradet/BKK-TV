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

class Epg private constructor(private val parts: List<Part>) {
    /** One XMLTV file: its channel ids mean nothing in another file, so a display-name resolves inside its own part. */
    private class Part(val programmes: Map<String, List<Programme>>, val idByName: Map<String, String>)

    constructor(programmes: Map<String, List<Programme>>, idByName: Map<String, String>) : this(listOf(Part(programmes, idByName)))

    val programmeCount = parts.sumOf { p -> p.programmes.values.sumOf { it.size } }
    val nameCount = parts.sumOf { it.idByName.size }

    /** Match by tvg-id first, then by channel display-name (case-insensitive); earlier files win. */
    private fun programmes(ch: Channel): List<Programme>? {
        val tvg = ch.tvgId?.lowercase()
        val name = ch.name.trim().lowercase()
        return tvg?.let { t -> parts.firstNotNullOfOrNull { it.programmes[t] } }
            ?: parts.firstNotNullOfOrNull { p -> p.idByName[name]?.let { p.programmes[it] } }
    }

    fun current(ch: Channel, now: Long): Programme? = programmes(ch)?.firstOrNull { now >= it.start && now < it.stop }

    /** The channel's programmes, sorted by start; empty when the guide has none for it. */
    fun schedule(ch: Channel): List<Programme> = programmes(ch).orEmpty()

    /** Programmes not yet over whose title contains [query] (2+ characters, any case), soonest first. */
    fun search(query: String, channels: List<Channel>, now: Long, limit: Int = 40): List<Pair<Channel, Programme>> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val out = ArrayList<Pair<Channel, Programme>>()
        for (ch in channels) for (p in schedule(ch)) if (p.stop > now && p.title.contains(q, ignoreCase = true)) out += ch to p
        return out.sortedBy { it.second.start }.take(limit)
    }

    /** The first programme that starts after [now]; the lists are sorted by start. */
    fun next(ch: Channel, now: Long): Programme? = programmes(ch)?.firstOrNull { it.start > now }

    /** L3 / Q6-1: guides from several EPG urls, each keeping its own channel ids; the earlier url wins. */
    operator fun plus(other: Epg) = Epg(parts + other.parts)
}

/** [t] rounded down to the half hour, for the guide's time ruler. */
fun floorHalfHour(t: Long) = t - Math.floorMod(t, 1_800_000L)

/** L3: how many EPG urls of one playlist are fetched and merged. */
const val EPG_MAX_URLS = 10 // shared by every playlist that is on (MAX_PLAYLISTS); the programme caps bound the memory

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
const val EPG_TAG_MAX = 64 * 1024 // R4-2: longest tag with its attributes
const val EPG_SPECIAL_MAX = 1024 * 1024 // longest comment or processing instruction (the parser may hold one whole)
const val EPG_PENDING_MAX = 10_000 // R5-1: programmes held until a later <channel> may claim them by display-name

/**
 * R4-2: refuses a tag longer than [max] bytes before the parser builds it, so one huge attribute cannot use up memory
 * (the byte cap alone allowed 150 MB). S6-5: a tag ends only at a '>' outside quotes, since '>' is legal inside an
 * attribute value; comments and processing instructions end at their own closing sequence and may be up to
 * [maxSpecial] bytes; CDATA, like text, is streamed by the parser and is not limited here.
 * The markup bytes are ASCII and never occur inside a multi-byte UTF-8 character; UTF-16 is refused by [prologIsSafe].
 */
class TagLengthGuard(
    input: InputStream,
    private val max: Int = EPG_TAG_MAX,
    private val maxSpecial: Int = EPG_SPECIAL_MAX,
) : FilterInputStream(input) {
    private enum class S { TEXT, OPEN, TAG, COMMENT, PI, CDATA }
    private var state = S.TEXT
    private var len = 0
    private var quote = 0
    private var tail = 0 // the last three bytes, for "-->", "?>" and "]]>"
    private val prefix = StringBuilder() // bytes after '<' until it is known what starts there

    private fun see(b: Int) {
        when (state) {
            S.TEXT -> if (b == '<'.code) open()
            S.OPEN -> {
                prefix.append(b.toChar())
                val p = prefix.toString()
                when {
                    p == "!--" -> enter(S.COMMENT)
                    p == "![CDATA[" -> enter(S.CDATA)
                    p == "?" -> enter(S.PI)
                    "!--".startsWith(p) || "![CDATA[".startsWith(p) -> {}
                    else -> { state = S.TAG; quote = 0; len = 0; for (c in p) tagByte(c.code) }
                }
            }
            S.TAG -> tagByte(b)
            S.COMMENT -> special(b, 0x2D2D3E, 0xFFFFFF, "comment") // -->
            S.PI -> special(b, 0x3F3E, 0xFFFF, "processing instruction") // ?>
            S.CDATA -> { tail = ((tail shl 8) or b) and 0xFFFFFF; if (tail == 0x5D5D3E) state = S.TEXT } // ]]>
        }
    }

    private fun open() { state = S.OPEN; prefix.setLength(0) }
    private fun enter(s: S) { state = s; len = 0; tail = 0 }

    private fun tagByte(b: Int) {
        when {
            quote != 0 -> if (b == quote) quote = 0
            b == '"'.code || b == '\''.code -> quote = b
            b == '>'.code -> { state = S.TEXT; return }
            b == '<'.code -> { open(); return } // a declaration inside a DOCTYPE internal subset
        }
        if (++len > max) throw IOException("XMLTV tag longer than ${max / 1024} KB")
    }

    private fun special(b: Int, end: Int, mask: Int, what: String) {
        tail = ((tail shl 8) or b) and 0xFFFFFF
        if ((tail and mask) == end) { state = S.TEXT; return }
        if (++len > maxSpecial) throw IOException("XMLTV $what longer than ${maxSpecial / 1024} KB")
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
