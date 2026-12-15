package com.bkktv.app

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

const val USER_AGENT = "BKKTV/1.0"
const val PLAYLIST_MAX_BYTES = 20L * 1024 * 1024 // SAC-1 (product numbers from the security review)
const val EPG_MAX_BYTES = 150L * 1024 * 1024
const val PLAYLIST_TIMEOUT_MS = 60_000L
const val EPG_TIMEOUT_MS = 300_000L
const val EPG_REFRESH_MS = 12 * 3600_000L
const val PLAYLIST_REFRESH_MS = 2 * 3600_000L // stream urls often carry tokens that expire within hours

private val CREDENTIAL_PARAMS = setOf(
    "username", "user", "password", "pass", "passwd", "pwd", "secret", "pin",
    "token", "access_token", "auth_token", "key", "api_key", "apikey", "auth", "sid", "mac",
    // R4-3: more login and signed-url names (Wowza wmsAuthSign, Akamai hdnts/hdnea/__token__)
    "login", "pw", "passcode", "credential", "credentials", "session", "sessionid", "session_id", "jwt",
    "signature", "sig", "auth_key", "access_key", "api-key", "x-api-key", "wmsauthsign", "hdnts", "hdnea", "__token__",
)
private val XTREAM_SHORT_ID = Regex("""\d+(\.(ts|m3u8))?""")
// Xtream-style: /<user>/<pass>/get.php, /live/<user>/<pass>/<id>.ts
private val XTREAM_ENDPOINTS = setOf("get.php", "xmltv.php", "player_api.php", "panel_api.php", "m3u", "m3u_plus")
private val XTREAM_PREFIXES = setOf("live", "movie", "series", "timeshift", "playlist")

/** S-4 / R2-4: an http (cleartext) URL that likely carries credentials in userinfo, path or query. */
fun exposesCredentials(url: String): Boolean {
    val u = url.trim()
    if (!u.startsWith("http://", ignoreCase = true)) return false
    val rest = u.substring(7)
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    if ('@' in authority) return true
    val path = rest.substring(authority.length).substringBefore('?').substringBefore('#')
    val seg = path.split('/').filter { it.isNotEmpty() }.map { it.lowercase() }
    if (seg.size >= 3 && seg.last() in XTREAM_ENDPOINTS) return true
    if (seg.size >= 4 && seg.first() in XTREAM_PREFIXES) return true // /live/<user>/<pass>/<id>; 3 segments is too common (R3-4)
    if (seg.size == 3 && XTREAM_SHORT_ID.matches(seg[2])) return true // R4-3: Xtream short form /<user>/<pass>/<id>
    val query = rest.substringAfter('?', "").substringBefore('#')
    val names = query.split('&', ';').map { p ->
        val name = p.substringBefore('=')
        (runCatching { URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)).lowercase().removePrefix("amp;") // R4-3: "&amp;" copied from HTML
    }.toSet()
    return names.any { it in CREDENTIAL_PARAMS } || ("u" in names && "p" in names) // lone ?p=2 / ?u=x are usually paging
}

/** True when both urls name the same host (case-insensitive); false when either cannot be parsed. */
fun sameHost(a: String, b: String): Boolean = runCatching {
    val ha = java.net.URI(a.trim()).host; val hb = java.net.URI(b.trim()).host
    ha != null && ha.equals(hb, ignoreCase = true)
}.getOrDefault(false)

/** R2-5: an https request whose final URL (after redirects) is no longer https. */
fun isDowngrade(requested: String, final: URL) =
    requested.trim().startsWith("https://", ignoreCase = true) && !final.protocol.equals("https", ignoreCase = true)

class FetchTimeoutException(ms: Long) : IOException("Timed out after ${ms / 1000} s")
class TooLargeException(max: Long) : IOException("Response larger than ${max / (1024 * 1024)} MB")

/** Throws [TooLargeException] once more than [max] bytes have been read (S-1). */
class CappedInputStream(input: InputStream, private val max: Long) : FilterInputStream(input) {
    private var count = 0L
    private fun add(n: Long) { count += n; if (count > max) throw TooLargeException(max) }
    override fun read(): Int = super.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }
    override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) add(it) }
    override fun markSupported() = false
}

/** Gunzips by magic bytes so .xml and .xml.gz both work; the cap applies to the decompressed bytes. */
fun openBody(raw: InputStream, maxBytes: Long): InputStream {
    val b = BufferedInputStream(raw)
    b.mark(2)
    val gz = b.read() == 0x1f && b.read() == 0x8b
    b.reset()
    return CappedInputStream(if (gz) GZIPInputStream(b) else b, maxBytes)
}

const val DNS_SYSTEM = 0
const val DNS_CLOUDFLARE = 1
const val DNS_GOOGLE = 2

/**
 * The resolver for every request the app makes (playlist, EPG, logos, streams, updates): the system one, or DNS over
 * HTTPS, which keeps the names out of the internet provider's sight and gets past DNS-based blocking. IP addresses
 * and LAN names (no dot, .local, localhost) always use the system resolver.
 */
object AppDns : Dns {
    @Volatile var mode = DNS_SYSTEM

    private val bootstrapClient by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }
    private fun doh(url: String, vararg ips: String) = DnsOverHttps.Builder().client(bootstrapClient).url(url.toHttpUrl())
        .bootstrapDnsHosts(ips.map { InetAddress.getByName(it) }) // IP literals: no lookup happens here
        .includeIPv6(false) // many TV boxes have no IPv6 route; an AAAA answer first would stall the connect
        .build()
    private val cloudflare by lazy { doh("https://cloudflare-dns.com/dns-query", "1.1.1.1", "1.0.0.1") }
    private val google by lazy { doh("https://dns.google/dns-query", "8.8.8.8", "8.8.4.4") }

    override fun lookup(hostname: String): List<InetAddress> {
        val local = isLocalName(hostname)
        return when {
            local || mode == DNS_SYSTEM -> Dns.SYSTEM.lookup(hostname)
            mode == DNS_GOOGLE -> google.lookup(hostname)
            else -> cloudflare.lookup(hostname)
        }
    }
}

/** IP literals and names that only the LAN or the device can resolve. */
fun isLocalName(host: String): Boolean {
    val h = host.trim().lowercase().removePrefix("[").removeSuffix("]")
    return h == "localhost" || '.' !in h || h.endsWith(".local") || ':' in h || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(h)
}

/** Shared client: no cross-protocol redirects (S-4 / R2-5), [AppDns], one connection pool for everything. */
val netClient: OkHttpClient by lazy {
    OkHttpClient.Builder().dns(AppDns).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
}

/** After a DNS change, so open connections made with the old resolver are not reused. */
fun dropConnections() { netClient.connectionPool.evictAll(); logoClient.connectionPool.evictAll() }

/**
 * GETs an http(s) URL (S-5) and parses the body on IO with a byte cap and a total deadline (S-1).
 * On timeout or cancel the call is cancelled, which unblocks a read stuck on a slow-drip server.
 */
suspend fun <T> fetch(url: String, maxBytes: Long, timeoutMs: Long, parse: (InputStream) -> T): T {
    if (!isUrl(url)) throw IOException("Only http/https URLs are supported")
    val req = try { Request.Builder().url(url.trim()).header("User-Agent", USER_AGENT).build() } catch (e: IllegalArgumentException) { throw IOException("Bad URL") }
    val call = netClient.newCall(req)
    val t0 = System.nanoTime()
    try {
        return withTimeout(timeoutMs) {
            launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            withContext(Dispatchers.IO) {
                call.execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}") // also a redirect that changes protocol
                    if (isDowngrade(url, r.request.url.toUrl())) throw IOException("Redirect from https to http refused") // R2-5
                    openBody(r.body!!.byteStream(), maxBytes).use(parse)
                }
            }.also { coroutineContext.cancelChildren() }
        }
    } catch (e: TimeoutCancellationException) {
        throw FetchTimeoutException(timeoutMs)
    } catch (e: IOException) { // the watchdog's cancel surfaces as "Canceled"
        currentCoroutineContext().ensureActive() // R4-1: a cancelled caller gets CancellationException, never "Socket closed"
        throw if ((System.nanoTime() - t0) / 1_000_000 >= timeoutMs) FetchTimeoutException(timeoutMs) else e
    } finally {
        call.cancel()
    }
}

const val LOGO_MAX_BYTES = 2L * 1024 * 1024
const val LOGO_DISK_CACHE_BYTES = 20L * 1024 * 1024

/** R4-3: one logo client per process, shared by every TvState's ImageLoader (shutdown() does not release it). */
val logoClient: OkHttpClient by lazy { logoHttpClient() }

const val LOGO_MAX_REDIRECTS = 5

/**
 * R2-2 / R2-3: client for channel logos. No https -> http redirect (http -> https is followed), a total deadline,
 * and a 2 MB body cap (by Content-Length up front, and by counting for chunked bodies).
 * An application interceptor (R3-1/R3-2): it sees the body after gunzip, where Content-Length is dropped, so the
 * counter is what enforces the cap for gzip responses. R4-1: it follows redirects itself, so an https -> http hop
 * is refused before the cleartext request is sent; the final-URL check stays as a second guard.
 */
fun logoHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .dns(AppDns)
    .callTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false)
    .addInterceptor { chain ->
        val req = chain.request()
        var r = chain.proceed(req)
        var hops = 0
        while (r.isRedirect) {
            val next = r.header("Location")?.let { r.request.url.resolve(it) } ?: break
            r.close()
            if (++hops > LOGO_MAX_REDIRECTS) throw IOException("Too many redirects")
            if (req.url.isHttps && !next.isHttps) throw IOException("Redirect from https to http refused")
            r = chain.proceed(req.newBuilder().url(next).build())
        }
        if (isDowngrade(req.url.toString(), r.request.url.toUrl())) { r.close(); throw IOException("Redirect from https to http refused") }
        val body = r.body ?: return@addInterceptor r
        if (body.contentLength() > LOGO_MAX_BYTES) { r.close(); throw TooLargeException(LOGO_MAX_BYTES) }
        val capped = object : ForwardingSource(body.source()) {
            var count = 0L
            override fun read(sink: Buffer, byteCount: Long) = super.read(sink, byteCount).also {
                if (it > 0) { count += it; if (count > LOGO_MAX_BYTES) throw TooLargeException(LOGO_MAX_BYTES) }
            }
        }
        r.newBuilder().body(capped.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
    }
    .build()
