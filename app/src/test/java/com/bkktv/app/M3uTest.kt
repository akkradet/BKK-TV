package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uTest {
    private val sample = """
        #EXTM3U url-tvg="http://epg.example/a.xml.gz, http://epg.example/b.xml"
        #EXTINF:-1 tvg-id="ch1" tvg-logo="http://l/1.png" group-title="News, World" tvg-chno="7",ช่อง ๑ News
        #EXTVLCOPT:http-user-agent=Custom/1.0
        #EXTVLCOPT:http-referrer=http://ref.example/
        http://s/1.m3u8
        #EXTINF:-1 tvg-id="ch2",DRM Channel
        #KODIPROP:inputstream.adaptive.license_type=clearkey
        #KODIPROP:inputstream.adaptive.license_key=0123456789abcdef0123456789abcdef:fedcba9876543210fedcba9876543210
        http://s/2.mpd
        #EXTINF:-1,Plain
        http://s/3.ts
    """.trimIndent()

    @Test fun header_epg_urls() = assertEquals(listOf("http://epg.example/a.xml.gz", "http://epg.example/b.xml"), parseM3u(sample).epgUrls)

    @Test fun x_tvg_url_header() = assertEquals(listOf("http://x/e.xml"), parseM3u("#EXTM3U x-tvg-url=\"http://x/e.xml\"\n").epgUrls)

    @Test fun channel_attributes_and_vlcopt() {
        val c = parseM3u(sample).channels[0]
        assertEquals("ช่อง ๑ News", c.name)
        assertEquals(7, c.number)
        assertEquals("ch1", c.tvgId)
        assertEquals("http://l/1.png", c.logo)
        assertEquals("News, World", c.group)
        assertEquals("Custom/1.0", c.userAgent)
        assertEquals("http://ref.example/", c.referrer)
        assertEquals("http://s/1.m3u8", c.url)
    }

    @Test fun kodiprop_clearkey() {
        val c = parseM3u(sample).channels[1]
        assertEquals("clearkey", c.licenseType)
        assertEquals("0123456789abcdef0123456789abcdef:fedcba9876543210fedcba9876543210", c.licenseKey)
    }

    @Test fun props_do_not_leak_to_next_entry() {
        val c = parseM3u(sample).channels[2]
        assertEquals("Plain", c.name)
        assertEquals(3, c.number)
        assertNull(c.userAgent); assertNull(c.licenseKey); assertNull(c.tvgId)
    }

    @Test fun duplicate_urls_get_unique_keys() {
        val c = parseM3u("#EXTM3U\n#EXTINF:-1,A\nhttp://x/1\n#EXTINF:-1,B\nhttp://x/1\n#EXTINF:-1,C\nhttp://x/1\n").channels
        assertEquals(listOf("http://x/1", "http://x/1#1", "http://x/1#2"), c.map { it.key })
    }

    @Test fun count() = assertEquals(3, parseM3u(sample).channels.size)

    // --- fix round 2 ---
    @Test fun literal_hash_url_does_not_collide() { // L6
        val c = parseM3u("#EXTM3U\n#EXTINF:-1,A\nhttp://x/1#1\n#EXTINF:-1,B\nhttp://x/1\n#EXTINF:-1,C\nhttp://x/1\n").channels
        assertEquals(3, c.map { it.key }.toSet().size)
        assertEquals("http://x/1#1", c[0].key)
    }

    @Test fun name_with_quotes_after_attributes() { // L7
        assertEquals("Foo \"HD\"", parseM3u("#EXTM3U\n#EXTINF:-1 tvg-name=\"x\",Foo \"HD\"\nhttp://s/1\n").channels[0].name)
        assertEquals("A, B", parseM3u("#EXTM3U\n#EXTINF:-1 group-title=\"G, H\",A, B\nhttp://s/1\n").channels[0].name)
    }

    @Test fun only_http_schemes_are_kept() { // S-5
        val pl = parseM3u(
            "#EXTM3U url-tvg=\"file:///sdcard/e.xml,https://e/x.xml\"\n" +
                "#EXTINF:-1 tvg-logo=\"content://x/logo\",Bad\nfile:///data/data/com.bkktv.app/shared_prefs/bkktv.xml\n" +
                "#EXTINF:-1 tvg-logo=\"content://x/logo\",Good\nhttps://s/1.m3u8\n",
        )
        assertEquals(listOf("https://e/x.xml"), pl.epgUrls)
        assertEquals(listOf("Good"), pl.channels.map { it.name })
        assertNull(pl.channels[0].logo)
    }

    // --- fix round 3 ---
    @Test fun name_containing_attribute_syntax_is_kept() { // N5
        val c = parseM3u("#EXTM3U\n#EXTINF:-1,Live=\"HD\"\nhttp://s/1\n#EXTINF:-1 tvg-id=\"a\",News x=\"y\"\nhttp://s/2\n").channels
        assertEquals("Live=\"HD\"", c[0].name)
        assertEquals("News x=\"y\"", c[1].name)
        assertEquals("a", c[1].tvgId)
    }

    @Test fun scheme_is_case_insensitive() { // N5
        assertEquals(listOf("HTTP://s/1"), parseM3u("#EXTM3U\n#EXTINF:-1,A\nHTTP://s/1\n").channels.map { it.url })
    }
}
