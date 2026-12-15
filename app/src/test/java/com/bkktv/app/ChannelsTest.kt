package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelsTest {
    private val chs = listOf("a", "b", "c", "d").mapIndexed { i, k -> Channel(i + 1, k.uppercase(), "http://s/$k", key = k) }
    private fun keys(l: List<Channel>) = l.map { it.key }

    @Test fun all_tab_keeps_playlist_order_without_saved_order() = assertEquals(listOf("a", "b", "c", "d"), keys(orderedChannels(chs, emptySet(), emptyList(), false)))

    @Test fun saved_order_first_rest_stable() = assertEquals(listOf("c", "a", "b", "d"), keys(orderedChannels(chs, emptySet(), listOf("c", "a", "gone"), false)))

    @Test fun favorites_tab_filters_then_orders() {
        assertEquals(listOf("b", "d"), keys(orderedChannels(chs, setOf("d", "b"), emptyList(), true)))
        assertEquals(listOf("d", "b"), keys(orderedChannels(chs, setOf("d", "b"), listOf("d"), true)))
        assertEquals(emptyList<String>(), keys(orderedChannels(chs, emptySet(), emptyList(), true)))
    }

    @Test fun zap_wraps_both_ways() {
        assertEquals("b", zapTarget(chs, "a", 1)?.key)
        assertEquals("a", zapTarget(chs, "d", 1)?.key)
        assertEquals("d", zapTarget(chs, "a", -1)?.key)
    }

    @Test fun zap_from_channel_not_in_list_lands_on_first_or_last() { // L1
        assertEquals("a", zapTarget(chs, "zz", 1)?.key)
        assertEquals("d", zapTarget(chs, "zz", -1)?.key)
        assertEquals("d", zapTarget(chs, null, -1)?.key)
    }

    @Test fun zap_empty_and_single() {
        assertNull(zapTarget(emptyList(), "a", 1))
        assertEquals("a", zapTarget(chs.take(1), "a", -1)?.key)
    }

    @Test fun move_up_down_and_edges() {
        assertEquals(listOf("b", "a", "c"), moved(listOf("a", "b", "c"), "b", -1))
        assertEquals(listOf("a", "c", "b"), moved(listOf("a", "b", "c"), "b", 1))
        assertNull(moved(listOf("a", "b"), "a", -1))
        assertNull(moved(listOf("a", "b"), "b", 1))
        assertNull(moved(listOf("a", "b"), "x", 1))
    }

    @Test fun toggle_favorite() {
        assertEquals(setOf("a"), emptySet<String>().toggled("a"))
        assertEquals(emptySet<String>(), setOf("a").toggled("a"))
    }

    private val grouped = listOf("News", null, "Sport", "News").mapIndexed { i, g -> Channel(i + 1, "C$i", "http://s/$i", group = g, key = "k$i") }

    @Test fun groups_in_first_seen_order_without_blanks() = assertEquals(listOf("News", "Sport"), groupsOf(grouped))

    @Test fun group_tab_filters_then_applies_its_own_order() {
        assertEquals(listOf("k0", "k3"), keys(orderedChannels(grouped, emptySet(), emptyList(), false, group = "News")))
        assertEquals(listOf("k3", "k0"), keys(orderedChannels(grouped, emptySet(), listOf("k3"), false, group = "News")))
        assertEquals(emptyList<String>(), keys(orderedChannels(grouped, emptySet(), emptyList(), false, group = "Movies")))
    }

    @Test fun channel_by_number() {
        assertEquals("c", channelByNumber(chs, 3)?.key)
        assertNull(channelByNumber(chs, 99))
    }

    @Test fun quality_from_name_tags() {
        assertEquals("FHD", qualityFromName("Sport FHD"))
        assertEquals("HD", qualityFromName("ช่อง 3 HD"))
        assertEquals("HD", qualityFromName("Ch3HD"))
        assertEquals("SD", qualityFromName("News (SD)"))
        assertEquals("FHD", qualityFromName("Movie 1080p"))
        assertEquals("HD", qualityFromName("Movie 720p"))
        assertNull(qualityFromName("HDTV Shopping")) // "HDTV" is a word, not a tag
        assertNull(qualityFromName("Channel 10800"))
        assertNull(qualityFromName("Thai PBS"))
    }

    @Test fun quality_from_video_height() {
        assertEquals("FHD", qualityFromHeight(1080))
        assertEquals("FHD", qualityFromHeight(2160))
        assertEquals("HD", qualityFromHeight(720))
        assertEquals("SD", qualityFromHeight(576))
        assertNull(qualityFromHeight(0))
    }

    @Test fun measured_height_wins_over_name_tag_and_name_is_the_fallback() {
        val ch5 = Channel(5, "CH5 HD", "http://s/5", key = "k5")
        val plain = Channel(6, "Discovery", "http://s/6", key = "k6")
        assertEquals("HD", qualityOf(ch5, emptyMap())) // not played yet: name tag
        assertEquals("FHD", qualityOf(ch5, mapOf("k5" to 1080))) // played: the stream offers 1080p
        assertNull(qualityOf(plain, emptyMap()))
        assertEquals("SD", qualityOf(plain, mapOf("k6" to 576)))
    }

    @Test fun retry_waits_longer_then_gives_up() {
        assertEquals(1000L, retryDelayMs(1))
        assertEquals(2000L, retryDelayMs(2))
        assertEquals(30_000L, retryDelayMs(RETRY_ATTEMPTS))
        assertNull(retryDelayMs(RETRY_ATTEMPTS + 1))
        assertNull(retryDelayMs(0))
    }

    @Test fun only_network_and_parsing_errors_retry() {
        assertEquals(true, isRetryable(2001)) // IO network connection failed
        assertEquals(true, isRetryable(2004)) // bad http status
        assertEquals(true, isRetryable(3002)) // manifest malformed
        assertEquals(false, isRetryable(4001)) // decoder init failed
        assertEquals(false, isRetryable(6004)) // DRM license acquisition failed
    }

    @Test fun same_channel_after_refresh() {
        val old = Channel(5, "Sport 1", "http://s/sport?token=old", tvgId = "sp1", key = "http://s/sport?token=old")
        val byKey = Channel(9, "Renamed", "http://s/sport?token=old", key = "http://s/sport?token=old")
        val byId = Channel(5, "Sport One", "http://s/sport?token=new", tvgId = "SP1", key = "http://s/sport?token=new")
        val byName = Channel(5, " sport 1 ", "http://s/sport?token=new", key = "http://s/sport?token=new")
        assertEquals(byKey, sameChannel(listOf(byId, byKey), old))
        assertEquals(byId, sameChannel(listOf(byName, byId), old))
        assertEquals(byName, sameChannel(listOf(byName), old))
        assertNull(sameChannel(listOf(Channel(1, "News", "http://n")), old))
    }

    @Test fun stable_key_drops_only_the_query() {
        assertEquals("http://h/a.m3u8", stableKey("http://h/a.m3u8?token=t1"))
        assertEquals("http://h/a.m3u8#1", stableKey("http://h/a.m3u8?token=t1#1"))
        assertEquals("http://h/a.m3u8#1", stableKey("http://h/a.m3u8#1"))
    }

    @Test fun keys_follow_a_rotated_token() {
        val now = listOf("a", "b").mapIndexed { i, k -> Channel(i + 1, k, "http://h/$k?token=t2", key = "http://h/$k?token=t2") } +
            Channel(3, "b2", "http://h/b?token=t2#1", key = "http://h/b?token=t2#1")
        val m = migratedKeys(listOf("http://h/a?token=t1", "http://h/b?token=t1#1", "http://h/b?token=t2", "http://h/gone?token=t1"), now)
        assertEquals(mapOf("http://h/a?token=t1" to "http://h/a?token=t2", "http://h/b?token=t1#1" to "http://h/b?token=t2#1"), m)
    }

    @Test fun ambiguous_keys_are_not_moved() {
        val now = listOf(Channel(1, "x", "u", key = "http://h/a?s=1"), Channel(2, "y", "u", key = "http://h/a?s=2"))
        assertEquals(emptyMap<String, String>(), migratedKeys(listOf("http://h/a?s=3"), now))
    }

    @Test fun keys_follow_a_token_in_the_path_by_tvg_id_then_name() {
        val now = listOf(
            Channel(1, "One HD", "u", tvgId = "one.th", key = "http://h/hls/T2/one.m3u8"),
            Channel(2, "Two", "u", key = "http://h/hls/T2/two.m3u8"),
            Channel(3, "Dup", "u", key = "http://h/hls/T2/d1.m3u8"),
            Channel(4, "Dup", "u", key = "http://h/hls/T2/d2.m3u8"),
        )
        val ids = mapOf(
            "http://h/hls/T1/one.m3u8" to ChannelId("ONE.th", "renamed"),
            "http://h/hls/T1/two.m3u8" to ChannelId(null, " two "),
            "http://h/hls/T1/d1.m3u8" to ChannelId(null, "Dup"),
        )
        val m = migratedKeys(ids.keys + "http://h/hls/T1/unknown.m3u8", now, ids)
        assertEquals(mapOf("http://h/hls/T1/one.m3u8" to "http://h/hls/T2/one.m3u8", "http://h/hls/T1/two.m3u8" to "http://h/hls/T2/two.m3u8"), m)
    }

    @Test fun unsupported_formats_are_not_retried() { // Q6-8
        assertEquals(false, isRetryable(3003))
        assertEquals(false, isRetryable(3004))
        assertEquals(false, isRetryable(2003))
        assertEquals(true, isRetryable(2001))
        assertEquals(true, isRetryable(2004))
    }

    @Test fun attempts_reset_only_after_a_long_unbroken_run() { // Q6-7
        assertEquals(5, attemptsAfterError(5, 2_000))
        assertEquals(5, attemptsAfterError(5, 30_000))
        assertEquals(0, attemptsAfterError(5, 30_001))
    }

    @Test fun a_removed_channel_does_not_hand_its_key_to_a_sibling() { // Q6-6
        val now = listOf(Channel(2, "B", "u", tvgId = "b", key = "http://h/live.m3u8?ch=b"))
        val ids = mapOf("http://h/live.m3u8?ch=a" to ChannelId("a", "A"))
        assertEquals(emptyMap<String, String>(), migratedKeys(ids.keys, now, ids))
        // without a stored identity the query-less match still applies (a rotated token)
        assertEquals(mapOf("http://h/live.m3u8?ch=a" to "http://h/live.m3u8?ch=b"), migratedKeys(ids.keys, now))
        // and with one that agrees, too
        val same = mapOf("http://h/live.m3u8?tok=1" to ChannelId("b", "B"))
        assertEquals(mapOf("http://h/live.m3u8?tok=1" to "http://h/live.m3u8?ch=b"), migratedKeys(same.keys, now, same))
    }

    @Test fun hidden_channels_and_groups_are_left_out() {
        val g = listOf(Channel(1, "A", "u", group = "News", key = "a"), Channel(2, "B", "u", group = "Kids", key = "b"), Channel(3, "C", "u", key = "c"))
        assertEquals(listOf("a", "c"), visibleChannels(g, emptySet(), setOf("Kids")).map { it.key })
        assertEquals(listOf("b"), visibleChannels(g, setOf("a", "c"), emptySet()).map { it.key })
        assertEquals(g, visibleChannels(g, emptySet(), emptySet()))
    }

    @Test fun recent_list_is_newest_first_unique_and_capped() {
        var r = emptyList<String>()
        for (k in listOf("a", "b", "a", "c")) r = pushRecent(r, k, max = 3)
        assertEquals(listOf("c", "a", "b"), r)
        assertEquals(listOf("d", "c", "a"), pushRecent(r, "d", max = 3))
        assertEquals(listOf("c", "a"), keys(recentChannels(chs, listOf("c", "gone", "a"))))
    }

    @Test fun channel_search_by_name_or_number() {
        assertEquals(listOf("b"), keys(searchChannels(chs, " b ")))
        assertEquals(listOf("c"), keys(searchChannels(chs, "3")))
        assertEquals(emptyList<String>(), keys(searchChannels(chs, "  ")))
    }

    @Test fun profiles_keep_playlist_zero_first_and_unprefixed() {
        assertEquals(listOf(Profile(0, "")), parseProfiles(""))
        val l = parseProfiles("3\tSports\n0\tHome\njunk\n3\tdup")
        assertEquals(listOf(Profile(0, "Home"), Profile(3, "Sports")), l)
        assertEquals(l, parseProfiles(formatProfiles(l)))
        assertEquals(4, nextProfileId(l))
        assertEquals(listOf(Profile(3, "Sports")), parseProfiles("3\tSports")) // playlist 0 was deleted
        assertEquals("fav", profileKey(0, "fav"))
        assertEquals("p3.fav", profileKey(3, "fav"))
    }

    @Test fun reminders_round_trip_and_fall_due_in_their_window() {
        val r = Reminder("http://h/a?x=1", 1_000_000L, "News\tat 8", "A")
        val back = parseReminders(formatReminders(listOf(r)))
        assertEquals(listOf(r.copy(title = "News at 8")), back)
        assertEquals(emptyList<Reminder>(), dueReminders(listOf(r), 1_000_000L - REMINDER_LEAD_MS - 1))
        assertEquals(listOf(r), dueReminders(listOf(r), 1_000_000L - REMINDER_LEAD_MS))
        assertEquals(emptyList<Reminder>(), dueReminders(listOf(r), 1_000_000L + REMINDER_LATE_MS))
        assertEquals(emptyList<Reminder>(), liveReminders(listOf(r), 1_000_000L + REMINDER_LATE_MS))
        val two = toggledReminder(listOf(r), r.copy(start = 5L))
        assertEquals(listOf(5L, 1_000_000L), two.map { it.start })
        assertEquals(listOf(5L), toggledReminder(two, r).map { it.start })
    }

    @Test fun pin_rules() {
        assertEquals(true, isPin("0042"))
        assertEquals(false, isPin("042"))
        assertEquals(false, isPin("12a4"))
        assertEquals(pinHash("1234", "s"), pinHash("1234", "s"))
        assertEquals(false, pinHash("1234", "s") == pinHash("1234", "t"))
    }

    @Test fun backup_round_trip() {
        val prefs = mapOf<String, Any>("playlist" to "http://h/a b?x=1\tz", "fav" to "k1\nk2\\k3", "active" to 2, "big" to 5_000_000_000L,
            "autostart" to true, "f" to 1.5f, "p1.order_all" to "a\nb")
        assertEquals(prefs, decodeBackup(encodeBackup(prefs)))
        assertEquals(prefs, decodeBackup("\uFEFF" + encodeBackup(prefs).replace("\n", "\r\n")))
        assertNull(decodeBackup("hello\ns\tk\tv"))
        assertNull(decodeBackup(BACKUP_HEADER + "\ni\tactive\tnot-a-number"))
        assertNull(decodeBackup(BACKUP_HEADER + "\nx\tk\tv"))
        assertEquals(emptyMap<String, Any>(), decodeBackup(BACKUP_HEADER + "\n"))
    }

    @Test fun multipart_file_field() {
        val body = "--XyZ\r\nContent-Disposition: form-data; name=\"other\"\r\n\r\nno\r\n" +
            "--XyZ\r\nContent-Disposition: form-data; name=\"file\"; filename=\"b.txt\"\r\nContent-Type: text/plain\r\n\r\nline1\nline2\r\n--XyZ--\r\n"
        assertEquals("line1\nline2", multipartField(body, "multipart/form-data; boundary=XyZ", "file"))
        assertNull(multipartField(body, "multipart/form-data", "file"))
        assertNull(multipartField(body, "multipart/form-data; boundary=XyZ", "missing"))
    }
}
