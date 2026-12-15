package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgTest {
    @Test fun time_utc_and_offsets() {
        assertEquals(1704067200000L, parseXmltvTime("20240101000000 +0000"))
        assertEquals(1704067200000L - 7 * 3600_000L, parseXmltvTime("20240101000000 +0700"))
        assertEquals(1704067200000L + 5 * 3600_000L + 30 * 60_000L, parseXmltvTime("20240101000000 -0530"))
        assertEquals(1704067200000L, parseXmltvTime("20240101000000")) // no offset = UTC
        assertEquals(1704067200000L + 60_000L, parseXmltvTime("202401010001 +0000")) // minute precision
        assertEquals(951782400000L, parseXmltvTime("20000229000000 +0000")) // leap day
        assertNull(parseXmltvTime("garbage"))
    }

    private val xml = """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <tv>
          <channel id="Ch1.th"><display-name>Channel One</display-name></channel>
          <channel id="ch2"><display-name>ช่อง สอง</display-name></channel>
          <programme start="20240101000000 +0000" stop="20240101010000 +0000" channel="ch1.th"><title lang="en">Midnight News</title><desc>x</desc></programme>
          <programme start="20240101010000 +0000" stop="20240101020000 +0000" channel="ch1.th"><title>One AM</title></programme>
          <programme start="20240101000000 +0000" stop="20240101030000 +0000" channel="ch2"><title>รายการดึก</title></programme>
        </tv>""".trimIndent()

    private fun ch(name: String, id: String? = null) = Channel(1, name, "http://u", tvgId = id)
    private val t0 = 1704067200000L

    @Test fun current_by_tvg_id_case_insensitive() {
        val epg = parseXmltv(xml.byteInputStream())
        assertEquals("Midnight News", epg.current(ch("x", "CH1.TH"), t0 + 30 * 60_000L)?.title)
        assertEquals("One AM", epg.current(ch("x", "ch1.th"), t0 + 90 * 60_000L)?.title)
    }

    @Test fun boundaries_start_inclusive_stop_exclusive() {
        val epg = parseXmltv(xml.byteInputStream())
        assertEquals("One AM", epg.current(ch("x", "ch1.th"), t0 + 3600_000L)?.title)
        assertNull(epg.current(ch("x", "ch1.th"), t0 + 7200_000L))
        assertNull(epg.current(ch("x", "ch1.th"), t0 - 1))
    }

    @Test fun fallback_to_name_incl_thai() {
        val epg = parseXmltv(xml.byteInputStream())
        assertEquals("Midnight News", epg.current(ch(" channel one "), t0 + 1000)?.title)
        assertEquals("รายการดึก", epg.current(ch("ช่อง สอง", "unknown-id"), t0 + 1000)?.title)
        assertNull(epg.current(ch("Nope"), t0 + 1000))
    }

    @Test fun window_filter_drops_old_programmes() {
        val epg = parseXmltv(xml.byteInputStream(), minStop = t0 + 2 * 3600_000L + 1)
        assertNull(epg.current(ch("x", "ch1.th"), t0 + 30 * 60_000L))
        assertEquals("รายการดึก", epg.current(ch("x", "ch2"), t0 + 2 * 3600_000L + 5)?.title)
    }

    // --- fix round 2 ---
    private fun doc(prolog: String, body: String = "") = "<?xml version=\"1.0\"?>\n$prolog\n<tv>$body</tv>"

    @Test fun doctype_without_entities_is_accepted() = assertEquals(true, prologIsSafe(doc("<!DOCTYPE tv SYSTEM \"xmltv.dtd\">")))

    @Test(expected = org.xml.sax.SAXException::class)
    fun billion_laughs_is_refused() {
        val lol = "<!DOCTYPE tv [<!ENTITY a \"lol\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\"><!ENTITY c \"&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;\">]>"
        parseXmltv(doc(lol, "<programme start=\"20240101000000\" stop=\"20240101010000\" channel=\"x\"><title>&c;</title></programme>").byteInputStream())
    }

    @Test(expected = org.xml.sax.SAXException::class)
    fun external_entity_is_refused() {
        parseXmltv(doc("<!DOCTYPE tv [<!ENTITY x SYSTEM \"file:///etc/hosts\">]>", "<channel id=\"a\"><display-name>&x;</display-name></channel>").byteInputStream())
    }

    @Test fun prolog_scanner_edge_cases() {
        assertEquals(false, prologIsSafe(doc("<!DOCTYPE tv [<!ENTITY % p \"x\">]>"))) // parameter entity
        assertEquals(false, prologIsSafe(doc("<!-- <tv> --><!DOCTYPE tv [<!ENTITY a \"x\">]>"))) // fake root inside a comment
        assertEquals(true, prologIsSafe(doc("<!DOCTYPE tv SYSTEM \"<!ENTITY\">"))) // only text in a literal
        assertEquals(false, prologIsSafe("<?xml version=\"1.0\"?><!-- " + "x".repeat(70_000))) // prolog never ends in the window
        assertEquals(false, prologIsSafe("\u0000<\u0000t\u0000v")) // UTF-16
        assertEquals(true, prologIsSafe("<tv/>"))
    }

    @Test fun padded_prolog_past_window_is_refused() {
        val pad = "<!-- " + "x".repeat(PROLOG_MAX_BYTES) + " -->"
        try { parseXmltv(doc(pad + "<!DOCTYPE tv [<!ENTITY a \"x\">]>").byteInputStream()); org.junit.Assert.fail() } catch (_: org.xml.sax.SAXException) {}
    }

    @Test fun title_is_capped_and_programme_count_is_capped() { // S-2
        val p = (0 until 5).joinToString("") { "<programme start=\"2024010100${it}000 +0000\" stop=\"2024010100${it}500 +0000\" channel=\"x\"><title>${"T".repeat(10_000)}</title></programme>" }
        val epg = parseXmltv(doc("", p).byteInputStream(), maxProgrammes = 3)
        assertEquals(EPG_TEXT_MAX, epg.current(ch("x", "x"), t0 + 60_000L)?.title?.length)
        assertNull(epg.current(ch("x", "x"), t0 + 3 * 600_000L + 60_000L)) // 4th programme dropped
    }

    @Test fun missing_stop_runs_until_next_start() { // L4
        val p = "<programme start=\"20240101010000 +0000\" channel=\"x\"><title>B</title></programme>" +
            "<programme start=\"20240101000000 +0000\" channel=\"x\"><title>A</title></programme>" +
            "<programme start=\"20240101020000 +0000\" channel=\"x\"><title>Last</title></programme>"
        val epg = parseXmltv(doc("", p).byteInputStream())
        assertEquals("A", epg.current(ch("x", "x"), t0 + 59 * 60_000L)?.title)
        assertEquals("B", epg.current(ch("x", "x"), t0 + 61 * 60_000L)?.title)
        assertNull(epg.current(ch("x", "x"), t0 + 121 * 60_000L)) // no next programme: end unknown, dropped
    }

    @Test fun over_long_ids_are_skipped() { // R2-1
        val long = "x".repeat(EPG_ID_MAX + 1)
        val doc = """<tv><channel id="$long"><display-name>Long</display-name></channel>
            <programme start="20240101000000 +0000" stop="20240101010000 +0000" channel="$long"><title>L</title></programme>
            <programme start="20240101000000 +0000" stop="20240101010000 +0000" channel="ok"><title>OK</title></programme></tv>"""
        val epg = parseXmltv(doc.byteInputStream())
        assertNull(epg.current(ch("Long"), t0 + 60_000L))
        assertNull(epg.current(ch("x", long), t0 + 60_000L))
        assertEquals("OK", epg.current(ch("x", "ok"), t0 + 60_000L)?.title)
    }

    // --- fix round 5 (R4-2): filter to the playlist's channels ---
    private fun prog(id: String, title: String) =
        "<programme start=\"20240101000000 +0000\" stop=\"20240101010000 +0000\" channel=\"$id\"><title>$title</title></programme>"

    @Test fun unwanted_programmes_do_not_count_toward_the_cap() {
        val body = (0 until 5).joinToString("") { prog("junk$it", "J") } + prog("want", "W")
        val filtered = parseXmltv(doc("", body).byteInputStream(), maxProgrammes = 2, wantedIds = setOf("want"), wantedNames = emptySet())
        assertEquals("W", filtered.current(ch("x", "want"), t0 + 60_000L)?.title)
        assertNull(filtered.current(ch("x", "junk0"), t0 + 60_000L)) // unwanted channel not kept
        val unfiltered = parseXmltv(doc("", body).byteInputStream(), maxProgrammes = 2)
        assertNull(unfiltered.current(ch("x", "want"), t0 + 60_000L)) // without the filter the cap is spent on junk
    }

    @Test fun wanted_channel_late_in_file_still_gets_programmes() {
        val n = EPG_MAX_NAMES + 1 // past the names cap, so only filtering keeps the late name
        val channels = (0 until n).joinToString("") { "<channel id=\"c$it\"><display-name>Other $it</display-name></channel>" } +
            "<channel id=\"late.th\"><display-name>Late Channel</display-name></channel>"
        val body = channels + (0 until 10).joinToString("") { prog("c$it", "O") } + prog("late.th", "Late Show")
        val wanted = setOf("late channel")
        val filtered = parseXmltv(doc("", body).byteInputStream(), maxProgrammes = 3, wantedIds = emptySet(), wantedNames = wanted)
        assertEquals("Late Show", filtered.current(ch(" Late Channel "), t0 + 60_000L)?.title) // matched by display name
        assertNull(filtered.current(ch("Other 0"), t0 + 60_000L))
        val unfiltered = parseXmltv(doc("", body).byteInputStream(), maxProgrammes = 3)
        assertNull(unfiltered.current(ch(" Late Channel "), t0 + 60_000L))
    }

    private fun xml(s: String) = parseXmltvR(s.byteInputStream())
    private fun parseXmltvR(i: java.io.InputStream, names: Set<String>? = null) =
        parseXmltv(i, wantedIds = if (names == null) null else emptySet(), wantedNames = names)
    private val now9 = 1_700_000_000_000L
    private fun p9(ch: String, title: String) =
        """<programme channel="$ch" start="20231114000000 +0000" stop="20231116000000 +0000"><title>$title</title></programme>"""

    @Test fun oversized_attribute_is_refused_before_it_is_built() { // R4-2
        val big = "<tv><programme channel=\"" + "a".repeat(EPG_TAG_MAX + 10) + "\" start=\"20231114000000\"/></tv>"
        try { xml(big); org.junit.Assert.fail("not refused") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("tag longer")) }
    }

    @Test fun normal_tags_and_long_text_pass_the_tag_guard() {
        val epg = xml("<tv>" + p9("a", "x".repeat(EPG_TAG_MAX * 2)) + "</tv>")
        assertEquals(1, epg.programmeCount)
    }

    @Test fun name_match_works_when_channel_comes_after_its_programmes() { // R5-1
        val doc = "<tv>" + p9("ch9", "News") + p9("other", "Skip") + """<channel id="ch9"><display-name>Nine HD</display-name></channel></tv>"""
        val epg = parseXmltvR(doc.byteInputStream(), setOf("nine hd"))
        assertEquals("News", epg.current(Channel(1, "Nine HD", "u"), now9)?.title)
        assertEquals(1, epg.programmeCount)
    }

    @Test fun guides_from_several_urls_merge_and_the_first_wins() { // L3
        val a = xml("<tv>" + p9("a", "A1") + p9("b", "B1") + "</tv>")
        val b = xml("<tv>" + p9("b", "B2") + p9("c", "C2") + "</tv>")
        val m = a + b
        assertEquals("A1", m.current(Channel(1, "x", "u", tvgId = "a"), now9)?.title)
        assertEquals("B1", m.current(Channel(2, "x", "u", tvgId = "b"), now9)?.title)
        assertEquals("C2", m.current(Channel(3, "x", "u", tvgId = "c"), now9)?.title)
        assertEquals(4, m.programmeCount) // both files are kept (each with its own ids), so the caps count all four
    }

    @Test fun gt_inside_an_attribute_does_not_end_the_tag() { // S6-5
        val chunk = "x".repeat(60 * 1024) + ">"
        val big = "<tv><programme channel=\"a\" title=\"" + chunk.repeat(3) + "\" start=\"20231114000000\"/></tv>"
        try { xml(big); org.junit.Assert.fail("not refused") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("tag longer")) }
    }

    @Test fun long_comments_cdata_and_quoted_gt_are_fine() { // S6-5: no false positives
        val doc = "<tv><!-- " + ("note > ".repeat(30_000)) + " -->" +
            "<channel id=\"a\"><display-name>A &gt; B</display-name></channel>" +
            "<programme channel=\"a\" start=\"20231114000000 +0000\" stop=\"20231116000000 +0000\" x=\"1 > 0\">" +
            "<title><![CDATA[" + "y".repeat(200 * 1024) + "]]></title></programme><?pi " + "z".repeat(100 * 1024) + "?></tv>"
        assertEquals(1, xml(doc).programmeCount)
    }

    @Test fun a_huge_comment_is_refused() {
        val doc = "<tv><!-- " + "c".repeat(EPG_SPECIAL_MAX + 10) + " --></tv>"
        try { xml(doc); org.junit.Assert.fail("not refused") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("comment longer")) }
    }

    @Test fun guard_skip_still_counts() {
        val g = TagLengthGuard(("<a " + "b".repeat(100)).byteInputStream(), max = 50)
        try { while (g.skip(10) > 0) {}; org.junit.Assert.fail("skip bypassed the guard") } catch (_: java.io.IOException) {}
    }

    @Test fun same_channel_id_in_two_files_stays_apart() { // Q6-1
        val a = xml("<tv><channel id=\"1\"><display-name>Alpha</display-name></channel>" + p9("1", "From A") + "</tv>")
        val b = xml("<tv><channel id=\"1\"><display-name>Bravo</display-name></channel>" + p9("1", "From B") + "</tv>")
        val m = a + b
        assertEquals("From A", m.current(Channel(1, "Alpha", "u"), now9)?.title)
        assertEquals("From B", m.current(Channel(2, "Bravo", "u"), now9)?.title)
    }

    @Test fun next_is_the_first_programme_after_now() {
        fun pr(start: String, stop: String, t: String) =
            """<programme channel="a" start="$start +0000" stop="$stop +0000"><title>$t</title></programme>"""
        val epg = xml("<tv>" + pr("20231114200000", "20231114210000", "Now") + pr("20231114210000", "20231114220000", "Then") +
            pr("20231114220000", "20231114230000", "Later") + "</tv>")
        val ch = Channel(1, "x", "u", tvgId = "a")
        val at = 1_699_993_800_000L // 2023-11-14 20:30 UTC
        assertEquals("Now", epg.current(ch, at)?.title)
        assertEquals("Then", epg.next(ch, at)?.title)
        assertEquals("Now", epg.next(ch, at - 3600_000L)?.title) // in a gap before the first one
        assertNull(epg.next(ch, at + 3 * 3600_000L))
    }

    @Test fun programme_search_finds_titles_not_yet_over() {
        fun pr(ch: String, start: String, stop: String, t: String) =
            """<programme channel="$ch" start="$start +0000" stop="$stop +0000"><title>$t</title></programme>"""
        val epg = xml("<tv>" + pr("a", "20231114180000", "20231114190000", "Old News") + pr("a", "20231114200000", "20231114210000", "Evening News") +
            pr("b", "20231114220000", "20231114230000", "Late news") + pr("b", "20231114210000", "20231114220000", "Film") + "</tv>")
        val a = Channel(1, "A", "u", tvgId = "a"); val b = Channel(2, "B", "u", tvgId = "b")
        val at = 1_699_993_800_000L // 2023-11-14 20:30 UTC
        assertEquals(listOf("Evening News", "Late news"), epg.search("news", listOf(a, b), at).map { it.second.title })
        assertEquals(emptyList<String>(), epg.search("n", listOf(a, b), at).map { it.second.title }) // one letter is too short
        assertEquals(listOf("Old News", "Evening News"), epg.schedule(a).map { it.title })
    }

    @Test fun half_hour_floor() {
        assertEquals(1_699_993_800_000L, floorHalfHour(1_699_993_800_000L + 29 * 60_000L))
        assertEquals(1_699_993_800_000L, floorHalfHour(1_699_993_800_000L))
    }
}
