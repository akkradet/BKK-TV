package com.bkktv.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Phone input: a one-page HTTP server on the TV's LAN address, so the long playlist URL is typed on a phone
 * instead of with the remote. It runs only while Settings is open on a TV, and every request must carry the
 * random token that is in the QR code, so nobody else on the network can read or change the URLs.
 */
class RemoteInput(
    private val current: () -> Pair<String, String>,
    private val backup: () -> String = { "" },
    private val onRestore: (String) -> Unit = {},
    private val onSubmit: (playlist: String, epg: String) -> Unit,
) {
    private val token = newToken()
    @Volatile private var server: ServerSocket? = null
    @Volatile private var host = "" // "<lan ip>:<port>", the only Host header accepted (S6-9)

    /** Starts listening and returns the address to open on the phone, or null when the TV has no LAN address. */
    fun start(): String? {
        val addr = lanAddress() ?: return null
        val ss = try { ServerSocket(0, 4, addr) } catch (_: IOException) { return null }
        server = ss
        host = "${addr.hostAddress}:${ss.localPort}"
        thread(name = "bkktv-remote", isDaemon = true) {
            while (!ss.isClosed) {
                val sock = try { ss.accept() } catch (_: IOException) { break } // close() unblocks accept()
                sock.use { serve(it) } // one client at a time: the page is used by one phone
            }
        }
        return "http://${addr.hostAddress}:${ss.localPort}/?t=$token"
    }

    fun stop() { runCatching { server?.close() }; server = null }

    private fun serve(sock: Socket) = try {
        sock.soTimeout = 5000 // a client that stops sending cannot hold the server
        // S6-2: nor can one that drips a byte every few seconds; the whole request must arrive in REMOTE_REQUEST_MS
        val req = readRequest(BufferedInputStream(DeadlineInputStream(sock.getInputStream(), REMOTE_REQUEST_MS)))
        val res = if (req == null) Response(400, page("Bad request")) else {
            val (playlist, epg) = current()
            handleRemote(req.method, req.target, req.body, token, playlist, epg, req.headers, host, backup)
        }
        val body = res.html.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 ${res.status} ${if (res.status == 200) "OK" else "Error"}\r\n" +
            "Content-Type: ${res.contentType}\r\nContent-Length: ${body.size}\r\n" + res.extraHeaders.joinToString("") { "$it\r\n" } +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'\r\nConnection: close\r\n\r\n"
        sock.getOutputStream().apply { write(head.toByteArray(Charsets.US_ASCII)); write(body); flush() }
        res.submitted?.let { (p, e) -> onSubmit(p, e) }
        res.restored?.let(onRestore)
    } catch (_: IOException) {
    } catch (_: RuntimeException) { // S6-1: one bad request must never end the server thread, let alone the app
    }
}

class Request(val method: String, val target: String, val body: String, val headers: Map<String, String> = emptyMap())
class Response(
    val status: Int,
    val html: String,
    val submitted: Pair<String, String>? = null,
    val contentType: String = "text/html; charset=utf-8",
    val extraHeaders: List<String> = emptyList(),
    val restored: String? = null, // a checked backup to apply
)

const val REMOTE_MAX_REQUEST = 32 * 1024
const val REMOTE_MAX_UPLOAD = 1024 * 1024 // a backup file sent to /restore
const val REMOTE_REQUEST_MS = 10_000L

/** S6-2: throws once [ms] have passed since it was opened; a socket's soTimeout bounds only each single read. */
class DeadlineInputStream(input: InputStream, private val ms: Long) : FilterInputStream(input) {
    private val end = System.nanoTime() + ms * 1_000_000
    private fun check() { if (System.nanoTime() - end > 0) throw SocketTimeoutException("request took longer than $ms ms") }
    override fun read(): Int { check(); return super.read() }
    override fun read(b: ByteArray, off: Int, len: Int): Int { check(); return super.read(b, off, len) }
}

/** Reads one HTTP/1.x request; null when it is malformed or larger than [REMOTE_MAX_REQUEST]. */
fun readRequest(input: InputStream): Request? {
    val head = ByteArrayOutputStream()
    var last4 = 0
    while (true) {
        val b = input.read()
        if (b < 0 || head.size() >= REMOTE_MAX_REQUEST) return null
        head.write(b)
        last4 = (last4 shl 8) or b
        if (last4 == 0x0D0A0D0A) break // \r\n\r\n
    }
    val lines = head.toString(Charsets.ISO_8859_1.name()).split("\r\n")
    val parts = lines.first().split(' ')
    if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) return null
    val length = lines.drop(1).firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
    val max = if (parts[1].startsWith("/restore")) REMOTE_MAX_UPLOAD else REMOTE_MAX_REQUEST
    if (length < 0 || length > max - head.size()) return null // S6-1: never add, an Int sum can wrap negative
    val body = ByteArray(length)
    var n = 0
    while (n < length) { val r = input.read(body, n, length - n); if (r < 0) return null; n += r }
    val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
    return Request(parts[0], parts[1], String(body, Charsets.UTF_8), headers)
}

/** application/x-www-form-urlencoded (also a query string) to a map; malformed escapes drop the field. */
fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.isNotEmpty() }.mapNotNull { p ->
    runCatching { URLDecoder.decode(p.substringBefore('='), "UTF-8") to URLDecoder.decode(p.substringAfter('=', ""), "UTF-8") }.getOrNull()
}.toMap()

private fun sameToken(a: String?, b: String) = a != null && MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

internal fun isHttpUrl(u: String) = (u.startsWith("http://", true) || u.startsWith("https://", true)) && u.substringAfter("//").isNotEmpty() && u.none { it.isWhitespace() }

/** "scheme://host/…": enough to recognise a saved URL without showing its credentials (S6-3). */
fun maskUrl(u: String): String {
    if (u.isBlank()) return ""
    val scheme = u.substringBefore("://", "")
    if (scheme.isEmpty()) return "…"
    val rest = u.substringAfter("://")
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    return "$scheme://${authority.substringAfterLast('@')}" + if (rest != authority) "/…" else ""
}

/**
 * The page logic, free of sockets so it is unit tested. GET shows the form, POST saves both URLs.
 * S6-3: the saved URLs are never sent to the phone; an empty field keeps the saved one.
 * S6-4: a cleartext URL that looks like it carries credentials is sent back once with a warning to confirm.
 * S6-9: with [expectedHost], the Host header must be it and a POST's Origin, when sent, must be this page,
 * which stops DNS rebinding and cross-site posts even if a token leaked.
 */
fun handleRemote(
    method: String, target: String, body: String, token: String, playlist: String, epg: String,
    headers: Map<String, String> = emptyMap(), expectedHost: String? = null, backup: () -> String = { "" },
): Response {
    if (expectedHost != null) {
        if (headers["host"] != expectedHost) return Response(403, page("Forbidden"))
        val origin = headers["origin"]
        if (method == "POST" && origin != null && origin != "http://$expectedHost") return Response(403, page("Forbidden"))
    }
    val path = target.substringBefore('?')
    val queryToken = parseForm(target.substringAfter('?', ""))["t"]
    if (path == "/backup" && method == "GET") {
        if (!sameToken(queryToken, token)) return Response(403, page("Scan the QR code on the TV again."))
        return Response(200, backup(), contentType = "text/plain; charset=utf-8", extraHeaders = listOf("Content-Disposition: attachment; filename=\"bkktv-backup.txt\""))
    }
    if (path == "/restore" && method == "POST") {
        if (!sameToken(queryToken, token)) return Response(403, page("Scan the QR code on the TV again."))
        val text = multipartField(body, headers["content-type"], "file")
        return if (text != null && decodeBackup(text) != null) Response(200, page("Restored on the TV. / กู้คืนบนทีวีแล้ว"), restored = text)
        else Response(200, page("That is not a BKK TV backup file. / ไฟล์นี้ไม่ใช่ไฟล์สำรองของ BKK TV"))
    }
    if (path != "/") return Response(404, page("Not found"))
    return when (method) {
        "GET" -> if (sameToken(parseForm(target.substringAfter('?', ""))["t"], token)) Response(200, form(token, "", "", playlist, epg, null, false))
        else Response(403, page("Scan the QR code on the TV again."))
        "POST" -> {
            val f = parseForm(body)
            if (!sameToken(f["t"], token)) return Response(403, page("Scan the QR code on the TV again."))
            val pIn = f["playlist"].orEmpty().trim()
            val eIn = f["epg"].orEmpty().trim()
            val p = pIn.ifEmpty { playlist }
            val e = eIn.ifEmpty { epg }
            fun again(error: String, confirm: Boolean = false) = Response(200, form(token, pIn, eIn, playlist, epg, error, confirm))
            when {
                !isHttpUrl(p) -> again("Playlist URL must start with http:// or https://")
                e.isNotEmpty() && !isHttpUrl(e) -> again("EPG URL must start with http:// or https://")
                (exposesCredentials(pIn) || exposesCredentials(eIn)) && f["confirm"] != "1" -> again(CREDENTIALS_WARNING, confirm = true)
                else -> Response(200, page("Sent to the TV. The playlist is loading now.<br>ส่งไปที่ทีวีแล้ว กำลังโหลดเพลย์ลิสต์"), p to e)
            }
        }
        else -> Response(405, page("Method not allowed"))
    }
}

private const val CREDENTIALS_WARNING = "This http:// URL seems to carry a login. It travels unencrypted, so others on the network " +
    "can read it. Use https:// if your provider offers it, or press Send again to use it anyway. / " +
    "ลิงก์ http:// นี้น่าจะมีรหัสผ่านอยู่ และส่งแบบไม่เข้ารหัส คนอื่นในเครือข่ายอ่านได้ ใช้ https:// ถ้าผู้ให้บริการรองรับ หรือกดส่งอีกครั้งเพื่อใช้ต่อ"

fun htmlEscape(s: String) = buildString(s.length) {
    for (c in s) when (c) {
        '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&#39;")
        else -> append(c)
    }
}

private const val STYLE = "<meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>BKK TV</title>" +
    "<style>body{font:16px system-ui,sans-serif;background:#0b1426;color:#fff;margin:0;padding:16px;max-width:640px}" +
    "label{display:block;margin:16px 0 6px}input{box-sizing:border-box;width:100%;padding:12px;font-size:16px;border-radius:8px;border:1px solid #4a5a78;background:#101d36;color:#fff}" +
    "button{margin-top:20px;width:100%;padding:14px;font-size:17px;border:0;border-radius:8px;background:#00d1ff;color:#000;font-weight:700}.err{color:#ffc107}</style>"

private fun page(msg: String) = "<!doctype html>$STYLE<h2>BKK TV</h2><p>$msg</p>"

/** [playlist]/[epg] are what the phone itself sent; [savedP]/[savedE] are shown only masked, as placeholders. */
private fun form(token: String, playlist: String, epg: String, savedP: String, savedE: String, error: String?, confirm: Boolean) =
    "<!doctype html>$STYLE<h2>BKK TV</h2>" +
    (error?.let { "<p class=err>${htmlEscape(it)}</p>" } ?: "") +
    "<form method=post action='/'><input type=hidden name=t value='${htmlEscape(token)}'>" +
    (if (confirm) "<input type=hidden name=confirm value=1>" else "") +
    "<label for=p>Playlist URL (M3U) / URL เพลย์ลิสต์</label><input id=p name=playlist type=url" +
    (if (savedP.isBlank()) " required" else "") + " value='${htmlEscape(playlist)}' placeholder='${htmlEscape(maskUrl(savedP))}' autocomplete=off>" +
    "<label for=e>EPG URL (XMLTV, optional) / URL ผังรายการ (ไม่บังคับ)</label><input id=e name=epg type=url" +
    " value='${htmlEscape(epg)}' placeholder='${htmlEscape(maskUrl(savedE))}' autocomplete=off>" +
    "<p>This adds a new playlist on the TV (a link it already has is skipped). / ลิงก์นี้จะถูกเพิ่มเป็นเพลย์ลิสต์ใหม่ในทีวี (ถ้ามีอยู่แล้วจะข้ามไป)</p>" +
    "<button>Send to TV / ส่งไปที่ทีวี</button></form>" +
    "<h3>Backup / สำรองข้อมูล</h3><p>The file holds every setting, including the playlist URLs. / ไฟล์มีการตั้งค่าทั้งหมด รวมถึงลิงก์เพลย์ลิสต์</p>" +
    "<p><a href='/backup?t=${htmlEscape(token)}' download='bkktv-backup.txt' style='color:#00d1ff'>Download backup / ดาวน์โหลดไฟล์สำรอง</a></p>" +
    "<form method=post action='/restore?t=${htmlEscape(token)}' enctype='multipart/form-data'>" +
    "<label for=f>Restore from a backup file / กู้คืนจากไฟล์สำรอง</label><input id=f name=file type=file required>" +
    "<button>Restore on TV / กู้คืนบนทีวี</button></form>"

/** Q6-11: 12 characters (60 bits) from an alphabet without 0/o and 1/l, short enough to type from the screen. */
private const val TOKEN_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"

private fun newToken(): String {
    val r = SecureRandom()
    return String(CharArray(12) { TOKEN_CHARS[r.nextInt(TOKEN_CHARS.length)] })
}

/** The TV's private IPv4 address; Wi-Fi and Ethernet first, never a VPN tunnel (S6-6), since the phone is on the LAN. */
private fun lanAddress(): InetAddress? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual && !isTunnel(it.name) }
        .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
}.getOrNull()

fun isTunnel(name: String) = listOf("tun", "ppp", "ipsec", "wg", "rmnet", "ccmni").any { name.startsWith(it) }
