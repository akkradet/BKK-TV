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
    private val onSubmit: (playlist: String, epg: String) -> Unit,
) {
    private val token = newToken()
    @Volatile private var server: ServerSocket? = null

    /** Starts listening and returns the address to open on the phone, or null when the TV has no LAN address. */
    fun start(): String? {
        val addr = lanAddress() ?: return null
        val ss = try { ServerSocket(0, 4, addr) } catch (_: IOException) { return null }
        server = ss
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
            handleRemote(req.method, req.target, req.body, token, playlist, epg)
        }
        val body = res.html.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 ${res.status} ${if (res.status == 200) "OK" else "Error"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n"
        sock.getOutputStream().apply { write(head.toByteArray(Charsets.US_ASCII)); write(body); flush() }
        res.submitted?.let { (p, e) -> onSubmit(p, e) }
    } catch (_: IOException) {
    } catch (_: RuntimeException) { // S6-1: one bad request must never end the server thread, let alone the app
    }
}

class Request(val method: String, val target: String, val body: String)
class Response(val status: Int, val html: String, val submitted: Pair<String, String>? = null)

const val REMOTE_MAX_REQUEST = 32 * 1024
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
    if (length < 0 || length > REMOTE_MAX_REQUEST - head.size()) return null // S6-1: never add, an Int sum can wrap negative
    val body = ByteArray(length)
    var n = 0
    while (n < length) { val r = input.read(body, n, length - n); if (r < 0) return null; n += r }
    return Request(parts[0], parts[1], String(body, Charsets.UTF_8))
}

/** application/x-www-form-urlencoded (also a query string) to a map; malformed escapes drop the field. */
fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.isNotEmpty() }.mapNotNull { p ->
    runCatching { URLDecoder.decode(p.substringBefore('='), "UTF-8") to URLDecoder.decode(p.substringAfter('=', ""), "UTF-8") }.getOrNull()
}.toMap()

private fun sameToken(a: String?, b: String) = a != null && MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

private fun isHttpUrl(u: String) = (u.startsWith("http://", true) || u.startsWith("https://", true)) && u.substringAfter("//").isNotEmpty() && u.none { it.isWhitespace() }

/** The page logic, free of sockets so it is unit tested. GET shows the form, POST saves both URLs. */
fun handleRemote(method: String, target: String, body: String, token: String, playlist: String, epg: String): Response {
    val path = target.substringBefore('?')
    if (path != "/") return Response(404, page("Not found"))
    return when (method) {
        "GET" -> if (sameToken(parseForm(target.substringAfter('?', ""))["t"], token)) Response(200, form(token, playlist, epg, null))
        else Response(403, page("Scan the QR code on the TV again."))
        "POST" -> {
            val f = parseForm(body)
            if (!sameToken(f["t"], token)) return Response(403, page("Scan the QR code on the TV again."))
            val p = f["playlist"].orEmpty().trim()
            val e = f["epg"].orEmpty().trim()
            when {
                !isHttpUrl(p) -> Response(200, form(token, p, e, "Playlist URL must start with http:// or https://"))
                e.isNotEmpty() && !isHttpUrl(e) -> Response(200, form(token, p, e, "EPG URL must start with http:// or https://"))
                else -> Response(200, page("Sent to the TV. The playlist is loading now.<br>ส่งไปที่ทีวีแล้ว กำลังโหลดเพลย์ลิสต์"), p to e)
            }
        }
        else -> Response(405, page("Method not allowed"))
    }
}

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

private fun form(token: String, playlist: String, epg: String, error: String?) = "<!doctype html>$STYLE<h2>BKK TV</h2>" +
    (error?.let { "<p class=err>${htmlEscape(it)}</p>" } ?: "") +
    "<form method=post action='/'><input type=hidden name=t value='${htmlEscape(token)}'>" +
    "<label for=p>Playlist URL (M3U) / URL เพลย์ลิสต์</label><input id=p name=playlist type=url required value='${htmlEscape(playlist)}' autocomplete=off>" +
    "<label for=e>EPG URL (XMLTV, optional) / URL ผังรายการ (ไม่บังคับ)</label><input id=e name=epg type=url value='${htmlEscape(epg)}' autocomplete=off>" +
    "<button>Send to TV / ส่งไปที่ทีวี</button></form>"

private fun newToken(): String {
    val b = ByteArray(16).also { SecureRandom().nextBytes(it) }
    return b.joinToString("") { "%02x".format(it) }
}

/** The TV's private IPv4 address (Wi-Fi or Ethernet); the phone must be on the same network. */
private fun lanAddress(): InetAddress? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
}.getOrNull()
