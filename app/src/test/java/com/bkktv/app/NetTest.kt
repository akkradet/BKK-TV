package com.bkktv.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

class NetTest {
    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    @Test fun cap_allows_exact_size() = assertEquals(1000, CappedInputStream(ByteArray(1000).inputStream(), 1000).readBytes().size)

    @Test(expected = TooLargeException::class)
    fun cap_throws_past_limit() { CappedInputStream(ByteArray(1001).inputStream(), 1000).readBytes() }

    @Test(expected = TooLargeException::class)
    fun cap_counts_single_byte_reads() { val s = CappedInputStream(ByteArray(3).inputStream(), 2); repeat(3) { s.read() } }

    @Test fun plain_and_gzip_bodies_are_read() {
        val text = "#EXTM3U\n".repeat(100).toByteArray()
        assertArrayEquals(text, openBody(text.inputStream(), 10_000).readBytes())
        assertArrayEquals(text, openBody(gzip(text).inputStream(), 10_000).readBytes())
    }

    @Test fun gzip_bomb_is_capped_after_decompression() {
        val bomb = gzip(ByteArray(20 * 1024 * 1024)) // 20 MB of zeros, about 20 KB compressed
        assertTrue(bomb.size < 100_000)
        try { openBody(bomb.inputStream(), 1024 * 1024).readBytes(); fail("bomb was not capped") } catch (_: TooLargeException) {}
    }

    @Test fun non_http_scheme_is_refused() = runBlocking {
        for (u in listOf("file:///data/data/com.bkktv.app/shared_prefs/bkktv.xml", "content://x/y", "ftp://h/p")) {
            try { fetch(u, 10, 1000) { it.readBytes() }; fail(u) } catch (e: IOException) { assertTrue(e.message!!.contains("http")) }
        }
    }

    /** A server that drips one byte every 100 ms never trips readTimeout; the total deadline must still end the fetch. */
    @Test fun slow_drip_hits_total_deadline() = runBlocking {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val r = sock.getInputStream().bufferedReader()
                    while (r.readLine().orEmpty().isNotEmpty()) {}
                    val o = sock.getOutputStream()
                    o.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n".toByteArray()); o.flush()
                    while (true) { o.write('#'.code); o.flush(); Thread.sleep(100) }
                }
            }
        }
        val t0 = System.nanoTime()
        try { fetch("http://127.0.0.1:${server.localPort}/p.m3u", 1_000_000, 700) { it.readBytes() }; fail("no timeout") } catch (_: FetchTimeoutException) {}
        val ms = (System.nanoTime() - t0) / 1_000_000
        server.close()
        assertTrue("took $ms ms", ms < 5_000)
    }

    @Test fun credential_warning_only_for_cleartext_with_credentials() { // S-4
        assertTrue(exposesCredentials("http://h:8080/get.php?username=a&password=b&type=m3u"))
        assertTrue(exposesCredentials("HTTP://user:pw@h/list.m3u"))
        assertTrue(exposesCredentials("http://h/epg.xml?token=abc"))
        assertEquals(false, exposesCredentials("https://h/get.php?username=a&password=b"))
        assertEquals(false, exposesCredentials("http://h/list.m3u"))
        assertEquals(false, exposesCredentials("http://h/a@b/list.m3u?x=1")) // @ in path, not userinfo
        assertEquals(false, exposesCredentials(""))
    }

    // --- fix round 3 ---

    /** One handler per accepted connection; the request headers are consumed first. */
    private fun serve(h: (OutputStream) -> Unit) = serveAll(listOf(h))
    private fun serveAll(handlers: List<(OutputStream) -> Unit>): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            runCatching {
                for (h in handlers) server.accept().use { sock ->
                    val r = sock.getInputStream().bufferedReader()
                    while (r.readLine().orEmpty().isNotEmpty()) {}
                    h(sock.getOutputStream()); sock.getOutputStream().flush()
                }
            }
        }
        return server
    }
    private fun OutputStream.head(status: String, vararg headers: String) =
        write(("HTTP/1.1 $status\r\n" + (headers.toList() + "Connection: close").joinToString("") { "$it\r\n" } + "\r\n").toByteArray())
    private fun ServerSocket.url(path: String = "/p.m3u") = "http://127.0.0.1:$localPort$path"

    @Test fun ok_200_body_is_parsed() = runBlocking { // N1 (a)
        val server = serve { it.head("200 OK", "Content-Length: 7"); it.write("#EXTM3U".toByteArray()) }
        assertEquals("#EXTM3U", fetch(server.url(), 1000, 5000) { String(it.readBytes()) })
        server.close()
    }

    @Test fun non_2xx_throws_http_status() = runBlocking { // N1 (b)
        val server = serve { it.head("404 Not Found", "Content-Length: 0") }
        try { fetch(server.url(), 1000, 5000) { it.readBytes() }; fail("no error") } catch (e: IOException) { assertEquals("HTTP 404", e.message) }
        server.close()
    }

    /** N1 (c) / M5: cancelling the caller during a blocked read must end in CancellationException, not the socket error, and promptly. */
    @Test fun cancel_during_blocked_read_is_a_prompt_cancellation() = runBlocking {
        val server = serve { it.head("200 OK"); it.write('#'.code); it.flush(); Thread.sleep(60_000) }
        var caught: Throwable? = null
        val t0 = System.nanoTime()
        val job = launch {
            try { fetch(server.url(), 1_000_000, 60_000) { it.readBytes() } } catch (e: Throwable) { caught = e; throw e }
        }
        delay(300)
        job.cancel(); job.join()
        val ms = (System.nanoTime() - t0) / 1_000_000
        server.close()
        assertTrue("took $ms ms (readTimeout is 30 s)", ms < 5_000)
        assertTrue("got $caught", caught is CancellationException)
    }

    @Test fun downgrade_check() { // R2-5
        assertTrue(isDowngrade("https://h/p", URL("http://h/p")))
        assertTrue(isDowngrade(" HTTPS://h/p", URL("http://h/p")))
        assertEquals(false, isDowngrade("https://h/p", URL("https://other/p")))
        assertEquals(false, isDowngrade("http://h/p", URL("http://other/p")))
    }

    @Test fun same_protocol_redirect_is_still_followed() = runBlocking { // R2-5: no false positive
        lateinit var server: ServerSocket
        server = serveAll(listOf(
            { it.head("302 Found", "Location: ${server.url("/b")}", "Content-Length: 0") },
            { it.head("200 OK", "Content-Length: 2"); it.write("ok".toByteArray()) },
        ))
        assertEquals("ok", fetch(server.url("/a"), 1000, 5000) { String(it.readBytes()) })
        server.close()
    }

    @Test fun credential_warning_path_and_extra_query_forms() { // R2-4
        for (u in listOf(
            "http://h:8080/user1/pass1/m3u_plus", "http://h/u/p/get.php", "http://h/u/p/xmltv.php",
            "http://h/live/u/p/123.ts", "http://h/playlist/u/p/m3u_plus", "http://h/portal.php?MAC=00:1A:79:00:00:01",
            "http://h/x?access_token=1", "http://h/x?api%5Fkey=1", "http://h/x?ApiKey=1", "http://h/x?u=a&p=b",
            "http://h/x?USER=a", "http://h/x?pass=b",
            // R3-4: added names and ';' as a separator
            "http://h/x?auth_token=1", "http://h/x?sid=1", "http://h/x?secret=1", "http://h/x?pin=1234",
            "http://h/x?a=1;password=x", "http://h/x?u=a;p=b",
        )) assertTrue(u, exposesCredentials(u))
        for (u in listOf(
            "https://h/live/u/p/123.ts", "https://h:8080/user1/pass1/m3u_plus", "http://h/tv/iptv/list.m3u",
            "http://h/list.m3u?type=m3u_plus", "http://h/a/m3u", "http://h/x?up=1", "http://h/x?%ZZ=1",
            // R3-4: false positives removed (3-segment prefix paths, lone u/p)
            "http://h/live/news/index.m3u8", "http://h/playlist/a/b.m3u", "http://h/playlist/u/p",
            "http://h/list.m3u?p=2", "http://h/x?u=x", "http://h/x?u=a&page=2",
        )) assertEquals(u, false, exposesCredentials(u))
    }

    private fun logo(server: ServerSocket) =
        logoHttpClient().newCall(Request.Builder().url(server.url("/l.png")).build()).execute().use { it.body!!.bytes() }

    @Test fun logo_client_has_total_deadline() = assertEquals(15_000, logoHttpClient().callTimeoutMillis) // R2-3

    @Test fun logo_gzip_inflating_past_cap_is_refused() { // R3-1: the cap counts decoded bytes
        val bomb = gzip(ByteArray(20 * 1024 * 1024))
        assertTrue(bomb.size < LOGO_MAX_BYTES)
        val server = serve { it.head("200 OK", "Content-Encoding: gzip", "Content-Length: ${bomb.size}"); it.write(bomb) }
        try { logo(server); fail("not refused") } catch (_: TooLargeException) {}
        server.close()
    }

    @Test fun logo_small_gzip_body_is_read() { // R3-1: no false positive
        val z = gzip("png".toByteArray())
        val server = serve { it.head("200 OK", "Content-Encoding: gzip", "Content-Length: ${z.size}"); it.write(z) }
        assertEquals("png", String(logo(server)))
        server.close()
    }

    /** R3-2: an http logo that redirects to https is followed. No TLS server here, so the https target is a closed
     *  port: following the redirect gives a connect error, while not following it would return the 301. */
    @Test fun logo_http_to_https_redirect_is_followed() {
        val closed = ServerSocket(0).run { close(); localPort }
        val server = serve { it.head("301 Moved Permanently", "Location: https://127.0.0.1:$closed/l.png", "Content-Length: 0") }
        try {
            logoHttpClient().newCall(Request.Builder().url(server.url("/l.png")).build()).execute().use { fail("redirect not followed: ${it.code}") }
        } catch (e: java.net.ConnectException) {} // it went to the https target
        server.close()
    }

    /** R2-2 / R3-2: an https logo whose final URL is http is refused. A test interceptor inside the logo interceptor
     *  stands in for the network and returns a response for a different (final) URL, so no TLS server is needed. */
    @Test fun logo_https_to_http_is_refused_and_https_to_https_is_not() {
        fun finalUrl(final: String) = logoHttpClient().newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request().newBuilder().url(final).build()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("png".toResponseBody()).build()
        }.build().newCall(Request.Builder().url("https://h/l.png").build()).execute().use { it.body!!.string() }
        try { finalUrl("http://h/l.png"); fail("downgrade not refused") } catch (e: IOException) { assertEquals("Redirect from https to http refused", e.message) }
        assertEquals("png", finalUrl("https://cdn.h/l.png"))
    }

    @Test fun logo_small_body_is_read() {
        val server = serve { it.head("200 OK", "Content-Length: 3"); it.write("png".toByteArray()) }
        assertEquals("png", String(logo(server)))
        server.close()
    }

    @Test fun logo_over_cap_by_content_length_is_refused() {
        val server = serve { it.head("200 OK", "Content-Length: ${LOGO_MAX_BYTES + 1}") }
        try { logo(server); fail("not refused") } catch (_: TooLargeException) {}
        server.close()
    }

    @Test fun logo_over_cap_without_content_length_is_refused() {
        val server = serve { o -> o.head("200 OK"); val chunk = ByteArray(64 * 1024); repeat(40) { o.write(chunk) } } // 2.5 MB, no length
        try { logo(server); fail("not refused") } catch (_: TooLargeException) {}
        server.close()
    }

    @Test fun credential_warning_r4_3_shapes() {
        for (u in listOf(
            "http://h:8080/user1/pass1/1234", "http://h/u/p/1234.ts", "http://h/u/p/55.m3u8",
            "http://h/x?login=a", "http://h/x?pw=b", "http://h/live.m3u8?wmsAuthSign=abc", "http://h/a.m3u8?hdnts=exp=1~hmac=2",
            "http://h/x?type=m3u&amp;password=b", "http://h/x?x-api-key=1", "http://h/x?jwt=e30",
        )) assertTrue(u, exposesCredentials(u))
        for (u in listOf(
            "http://h/tv/list/index.m3u8", "http://h/a/b/c/1234", "http://h/news/2024/list.m3u", "http://h/x?session_count=1",
        )) assertEquals(u, false, exposesCredentials(u))
    }

    /** R4-1: an https logo redirected to http is refused before any request goes to the http url. */
    @Test fun logo_https_to_http_redirect_is_refused_before_sending() {
        val seen = ArrayList<String>()
        val client = logoHttpClient().newBuilder().addInterceptor { chain ->
            seen += chain.request().url.toString()
            val b = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            if (chain.request().url.isHttps) b.code(301).message("Moved").header("Location", "http://h/l.png").body("".toResponseBody()).build()
            else b.code(200).message("OK").body("png".toResponseBody()).build()
        }.build()
        try { client.newCall(Request.Builder().url("https://h/l.png").build()).execute().close(); fail("downgrade not refused") }
        catch (e: IOException) { assertEquals("Redirect from https to http refused", e.message) }
        assertEquals(listOf("https://h/l.png"), seen)
    }

    @Test fun logo_redirect_loop_is_cut() {
        var n = 0
        val client = logoHttpClient().newBuilder().addInterceptor { chain ->
            n++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", "/l.png").body("".toResponseBody()).build()
        }.build()
        try { client.newCall(Request.Builder().url("https://h/l.png").build()).execute().close(); fail("loop not cut") }
        catch (e: IOException) { assertEquals("Too many redirects", e.message) }
        assertEquals(LOGO_MAX_REDIRECTS + 1, n)
    }

    @Test fun same_host_check() { // S6-8
        assertTrue(sameHost("https://CDN.h/key", "http://cdn.h/live.mpd"))
        assertEquals(false, sameHost("https://lic.other/key", "http://cdn.h/live.mpd"))
        assertEquals(false, sameHost("01234567:89abcdef", "http://cdn.h/live.mpd")) // an inline ClearKey pair, not a url
    }

    @Test fun local_names_skip_doh() {
        for (h in listOf("localhost", "127.0.0.1", "192.168.1.20", "nas", "tv.local", "[::1]", "fe80::1")) assertTrue(h, isLocalName(h))
        for (h in listOf("cloudflare.com", "cdn.example.co.th", "1.example")) assertEquals(h, false, isLocalName(h))
    }

    @Test fun update_file_is_parsed_and_checked() {
        val sha = "a".repeat(64)
        val json = "{ \"versionCode\": 7, \"versionName\": \"1.2\", \"apk\": \"https://h/x.apk\", \"sha256\": \"" + sha.uppercase() +
            "\", \"notes\": \"Line 1\\nnew \\\"menu\\\" \\u0e01\" }"
        assertEquals(UpdateInfo(7, "1.2", "https://h/x.apk", sha, "Line 1\nnew \"menu\" \u0e01"), parseUpdateInfo(json))
        assertEquals(null, parseUpdateInfo("{\"versionCode\":7,\"apk\":\"http://h/x.apk\",\"sha256\":\"$sha\"}")) // cleartext APK
        assertEquals(null, parseUpdateInfo("{\"versionCode\":7,\"apk\":\"https://h/x.apk\",\"sha256\":\"abc\"}")) // no real checksum
        assertEquals(null, parseUpdateInfo("{\"apk\":\"https://h/x.apk\",\"sha256\":\"$sha\"}"))
        assertEquals("7", parseUpdateInfo("{\"versionCode\":7,\"apk\":\"https://h/x.apk\",\"sha256\":\"$sha\"}")!!.versionName)
    }
}
