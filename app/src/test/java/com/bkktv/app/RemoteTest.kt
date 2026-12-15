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
        val ok = handleRemote("GET", "/?t=$token", "", token, "http://p/list.m3u", "")
        assertEquals(200, ok.status)
        assertTrue(ok.html.contains("value='http://p/list.m3u'"))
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
        val r = handleRemote("GET", "/?t=$token", "", token, "http://p/'><script>", "")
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
}
