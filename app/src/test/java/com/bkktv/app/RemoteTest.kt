package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTest {
    private val token = "abc123"
    private fun post(body: String) = handleRemote("POST", "/", body, token, "", "")

    @Test fun get_needs_the_token() {
        assertEquals(403, handleRemote("GET", "/", "", token, "http://p", "").status)
        assertEquals(403, handleRemote("GET", "/?t=wrong", "", token, "http://p", "").status)
        val ok = handleRemote("GET", "/?t=$token", "", token, "http://u:pw@p/list.m3u?password=x", "")
        assertEquals(200, ok.status)
        assertFalse(ok.html.contains("list.m3u")) // S6-3: the saved URL is not sent, only its host
        assertFalse(ok.html.contains("pw"))
        assertTrue(ok.html.contains("placeholder='http://p/…'"))
        assertNull(ok.submitted)
    }

    @Test fun post_needs_the_token_in_the_body() {
        assertEquals(403, post("playlist=http%3A%2F%2Fp").status)
        assertEquals(403, handleRemote("POST", "/?t=$token", "playlist=http%3A%2F%2Fp", token, "", "").status)
    }

    @Test fun post_saves_both_urls() {
        val r = post("t=$token&playlist=+https%3A%2F%2Fp%2Fa.m3u%3Fx%3D1%26y%3D2+&epg=http%3A%2F%2Fe%2Fg.xml.gz")
        assertEquals(200, r.status)
        assertEquals("https://p/a.m3u?x=1&y=2" to "http://e/g.xml.gz", r.submitted)
    }

    @Test fun post_rejects_non_http_urls() {
        assertNull(post("t=$token&playlist=file%3A%2F%2F%2Fsdcard%2Fx").submitted)
        assertNull(post("t=$token&playlist=").submitted)
        assertNull(post("t=$token&playlist=http%3A%2F%2Fp&epg=javascript%3Aalert(1)").submitted)
        assertEquals("http://p" to "", post("t=$token&playlist=http%3A%2F%2Fp&epg=").submitted)
    }

    @Test fun other_paths_and_methods() {
        assertEquals(404, handleRemote("GET", "/favicon.ico", "", token, "", "").status)
        assertEquals(405, handleRemote("PUT", "/", "", token, "", "").status)
    }

    @Test fun values_are_escaped_into_the_form() {
        val r = handleRemote("GET", "/?t=$token", "", token, "http://p'><script>/x", "")
        assertFalse(r.html.contains("<script>"))
        assertTrue(r.html.contains("&#39;&gt;&lt;script&gt;"))
    }

    @Test fun read_request_parses_line_and_body() {
        val raw = "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 7\r\n\r\nt=a&b=c"
        val r = readRequest(raw.byteInputStream())!!
        assertEquals("POST", r.method)
        assertEquals("/", r.target)
        assertEquals("t=a&b=c", r.body)
    }

    @Test fun read_request_rejects_junk_and_oversize() {
        assertNull(readRequest("hello\r\n\r\n".byteInputStream()))
        assertNull(readRequest("GET / HTTP/1.1\r\nHost: x".byteInputStream())) // never ends
        assertNull(readRequest("POST / HTTP/1.1\r\nContent-Length: 999999\r\n\r\n".byteInputStream()))
        assertNull(readRequest("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nshort".byteInputStream()))
        assertNull(readRequest(("GET /" + "a".repeat(REMOTE_MAX_REQUEST) + " HTTP/1.1\r\n\r\n").byteInputStream()))
    }

    @Test fun form_parsing_drops_bad_escapes() {
        assertEquals(mapOf("a" to "1 2", "b" to ""), parseForm("a=1+2&b=&c=%zz"))
    }

    @Test fun huge_content_length_cannot_wrap_the_size_check() { // S6-1
        assertNull(readRequest("POST / HTTP/1.1\r\nContent-Length: 2147483647\r\n\r\n".byteInputStream()))
        assertNull(readRequest("POST / HTTP/1.1\r\nContent-Length: 2147450000\r\n\r\nx".byteInputStream()))
    }

    @Test fun a_request_past_its_deadline_is_cut() { // S6-2
        val s = DeadlineInputStream("GET / HTTP/1.1\r\n\r\n".byteInputStream(), 30)
        s.read()
        Thread.sleep(60)
        try { s.read(); org.junit.Assert.fail("deadline not enforced") } catch (_: java.net.SocketTimeoutException) {}
        assertEquals("GET", readRequest(DeadlineInputStream("GET / HTTP/1.1\r\n\r\n".byteInputStream(), 5000))!!.method)
    }

    @Test fun empty_fields_keep_the_saved_urls() { // S6-3
        val r = handleRemote("POST", "/", "t=$token&playlist=&epg=", token, "https://saved/p.m3u", "https://saved/e.xml")
        assertEquals("https://saved/p.m3u" to "https://saved/e.xml", r.submitted)
        val r2 = handleRemote("POST", "/", "t=$token&playlist=https%3A%2F%2Fnew%2Fp&epg=", token, "https://saved/p.m3u", "https://saved/e.xml")
        assertEquals("https://new/p" to "https://saved/e.xml", r2.submitted)
    }

    @Test fun cleartext_credentials_need_a_second_send() { // S6-4
        val body = "t=$token&playlist=http%3A%2F%2Fh%2Fget.php%3Fusername%3Du%26password%3Dp"
        val first = handleRemote("POST", "/", body, token, "", "")
        assertNull(first.submitted)
        assertTrue(first.html.contains("name=confirm value=1"))
        assertEquals("http://h/get.php?username=u&password=p" to "", handleRemote("POST", "/", "$body&confirm=1", token, "", "").submitted)
        assertEquals("https://h/get.php?username=u&password=p" to "",
            handleRemote("POST", "/", "t=$token&playlist=https%3A%2F%2Fh%2Fget.php%3Fusername%3Du%26password%3Dp", token, "", "").submitted)
    }

    @Test fun host_and_origin_are_checked() { // S6-9
        val h = "10.0.0.5:4000"
        assertEquals(403, handleRemote("GET", "/?t=$token", "", token, "", "", mapOf("host" to "evil.example:4000"), h).status)
        assertEquals(403, handleRemote("GET", "/?t=$token", "", token, "", "", emptyMap(), h).status)
        assertEquals(200, handleRemote("GET", "/?t=$token", "", token, "", "", mapOf("host" to h), h).status)
        val body = "t=$token&playlist=https%3A%2F%2Fp"
        assertEquals(403, handleRemote("POST", "/", body, token, "", "", mapOf("host" to h, "origin" to "http://evil.example"), h).status)
        assertEquals("https://p" to "", handleRemote("POST", "/", body, token, "", "", mapOf("host" to h, "origin" to "http://$h"), h).submitted)
    }

    @Test fun request_headers_are_parsed_case_insensitively() {
        val r = readRequest("GET / HTTP/1.1\r\nHOST: 10.0.0.5:4000\r\nOrigin: http://x\r\n\r\n".byteInputStream())!!
        assertEquals("10.0.0.5:4000", r.headers["host"])
        assertEquals("http://x", r.headers["origin"])
    }

    @Test fun masked_urls_show_only_scheme_and_host() {
        assertEquals("http://h:8080/…", maskUrl("http://user:pw@h:8080/get.php?password=x"))
        assertEquals("https://h", maskUrl("https://h"))
        assertEquals("", maskUrl(""))
    }

    @Test fun vpn_interfaces_are_skipped() { // S6-6
        assertTrue(isTunnel("tun0")); assertTrue(isTunnel("ppp0")); assertTrue(isTunnel("wg0"))
        assertFalse(isTunnel("wlan0")); assertFalse(isTunnel("eth0"))
    }

    @Test fun backup_download_and_restore_need_the_token() {
        assertEquals(403, handleRemote("GET", "/backup?t=bad", "", token, "", "", backup = { "secret" }).status)
        val ok = handleRemote("GET", "/backup?t=$token", "", token, "", "", backup = { BACKUP_HEADER + "\n" })
        assertEquals(200, ok.status)
        assertTrue(ok.contentType.startsWith("text/plain"))
        assertEquals(BACKUP_HEADER + "\n", ok.html)
        val ct = mapOf("content-type" to "multipart/form-data; boundary=B")
        fun up(text: String) = "--B\r\nContent-Disposition: form-data; name=\"file\"; filename=\"x\"\r\n\r\n$text\r\n--B--\r\n"
        assertEquals(403, handleRemote("POST", "/restore?t=bad", up(BACKUP_HEADER), token, "", "", ct).status)
        assertEquals(BACKUP_HEADER + "\ns\tplaylist\thttp://p", handleRemote("POST", "/restore?t=$token", up(BACKUP_HEADER + "\ns\tplaylist\thttp://p"), token, "", "", ct).restored)
        assertNull(handleRemote("POST", "/restore?t=$token", up("not a backup"), token, "", "", ct).restored)
    }

    @Test fun restore_upload_may_be_larger_than_a_form() {
        val big = "x".repeat(100_000)
        assertNull(readRequest("POST / HTTP/1.1\r\nContent-Length: ${big.length}\r\n\r\n$big".byteInputStream()))
        assertEquals(big.length, readRequest("POST /restore?t=a HTTP/1.1\r\nContent-Length: ${big.length}\r\n\r\n$big".byteInputStream())!!.body.length)
    }
}
