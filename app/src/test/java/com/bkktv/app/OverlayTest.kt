package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayTest {
    @Test fun noPlaylistOpensSettings() =
        assertEquals(Overlay.Settings, overlayForEmptyPlaylist(Overlay.None, settingsLocked = false))

    @Test fun noPlaylistLeavesAnOpenPageAlone() { // e.g. the last playlist turned off on its own page, or the add steps
        assertNull(overlayForEmptyPlaylist(Overlay.PlaylistPage, settingsLocked = false))
        assertNull(overlayForEmptyPlaylist(Overlay.AddPlaylist, settingsLocked = false))
        assertNull(overlayForEmptyPlaylist(Overlay.Url, settingsLocked = false))
    }

    @Test fun noPlaylistDoesNotOpenALockedSettings() = // S7-2
        assertNull(overlayForEmptyPlaylist(Overlay.None, settingsLocked = true))
}

class MergeTest {
    private fun ch(url: String, group: String? = null, number: Int = 1) = Channel(number, url, url, group = group)

    @Test fun profilesKeepOnOff() {
        val l = listOf(Profile(0, "Home"), Profile(3, "Sport", enabled = false))
        assertEquals(l, parseProfiles(formatProfiles(l)))
        assertEquals(listOf(Profile(0, "Home")), parseProfiles("0\tHome")) // saved before playlists could be off
    }

    @Test fun playlistZeroKeepsItsKeys() {
        val pl = Playlist(listOf(ch("http://a/1", "News")), emptyList())
        assertEquals(pl, fromSource(0, pl))
    }

    @Test fun otherPlaylistsGetTheirOwnKeysAndGroups() {
        val c = fromSource(2, Playlist(listOf(ch("http://a/1", "News")), emptyList())).channels.single()
        assertEquals("http://a/1", c.url) // still plays the same url
        assertEquals(2, sourceOf(c.key)); assertEquals("http://a/1", rawOf(c.key))
        assertEquals(2, sourceOf(c.group!!)); assertEquals("News", rawOf(c.group!!))
        assertEquals(0, sourceOf("http://a/1")); assertEquals("http://a/1", rawOf("http://a/1"))
    }

    @Test fun theSameUrlInTwoPlaylistsStaysTwoChannels() {
        val a = fromSource(0, Playlist(listOf(ch("http://a/1")), emptyList()))
        val b = fromSource(1, Playlist(listOf(ch("http://a/1")), emptyList()))
        assertEquals(2, mergePlaylists(listOf(a, b)).channels.map { it.key }.distinct().size)
    }

    @Test fun severalPlaylistsAreNumberedThrough() {
        val a = Playlist(listOf(ch("http://a/1", number = 7), ch("http://a/2", number = 9)), listOf("http://g/a.xml"))
        val b = fromSource(1, Playlist(listOf(ch("http://b/1", number = 7)), listOf("http://g/a.xml", "http://g/b.xml")))
        val m = mergePlaylists(listOf(a, b))
        assertEquals(listOf(1, 2, 3), m.channels.map { it.number })
        assertEquals(listOf("http://g/a.xml", "http://g/b.xml"), m.epgUrls)
        assertEquals(a, mergePlaylists(listOf(a))) // one playlist keeps its own numbers
    }

    @Test fun groupLabelsNameThePlaylistOnlyWhenThereAreSeveral() {
        val names = mapOf(0 to "Home", 1 to "Sport")
        assertEquals("News", formatGroupLabel("News", several = false) { names.getValue(it) })
        assertEquals("Football", formatGroupLabel(sourceKey(1, "Football"), several = false) { names.getValue(it) })
        assertEquals("Home: News", formatGroupLabel("News", several = true) { names.getValue(it) })
        assertEquals("Sport: Football", formatGroupLabel(sourceKey(1, "Football"), several = true) { names.getValue(it) })
    }

    @Test fun oldPlaylistDataMovesIntoTheSharedLists() {
        val all = mapOf(
            "playlist" to "http://home/p.m3u", "fav" to "http://h/1", "order_all" to "http://h/2\nhttp://h/1",
            "p1.playlist" to "http://sport/p.m3u", "p1.epg" to "http://sport/e.xml", "p1.fav" to "http://s/1\nhttp://s/2",
            "p1.hidden_groups" to "Golf", "p1.locked_groups" to "Adult", "p1.order_all" to "http://s/2",
            "p1.order_g:Football" to "http://s/1", "p1.heights" to "1080\thttp://s/1", "p1.last" to "http://s/1",
        )
        val (put, remove) = mergedProfilePrefs(all, listOf(Profile(0, ""), Profile(1, "Sport")))
        val s1 = sourceKey(1, "http://s/1"); val s2 = sourceKey(1, "http://s/2")
        assertEquals(listOf("http://h/1", s1, s2).joinToString("\n"), put["fav"])
        assertEquals(listOf("http://h/2", "http://h/1", s2).joinToString("\n"), put["order_all"])
        assertEquals(s1, put["order_g:" + sourceKey(1, "Football")])
        assertEquals(sourceKey(1, "Golf"), put["hidden_groups"])
        assertEquals(sourceKey(1, "Adult"), put["locked_groups"])
        // its links stay; everything else of playlist 1 goes, and playlist 0 is left as it was
        assertEquals(setOf("p1.fav", "p1.hidden_groups", "p1.locked_groups", "p1.order_all", "p1.order_g:Football", "p1.heights", "p1.last"), remove)
        assertNull(put["playlist"])
    }

    @Test fun onlyThePlaylistInUseStaysOnAfterTheUpgrade() { // S8-1
        val all = mapOf("active" to 2, "p1.playlist" to "http://a", "p2.playlist" to "http://b")
        val (put, _) = mergedProfilePrefs(all, listOf(Profile(0, "Home"), Profile(1, "A"), Profile(2, "B")))
        assertEquals(listOf(Profile(0, "Home", false), Profile(1, "A", false), Profile(2, "B", true)), parseProfiles(put.getValue("profiles")))
        val (single, _) = mergedProfilePrefs(mapOf("playlist" to "http://a"), listOf(Profile(0, "")))
        assertNull(single["profiles"]) // one playlist: nothing to turn off
    }

    @Test fun recentAndExistingGroupOrdersMergeAndP1IsNotP10() {
        val all = mapOf(
            "recent" to "http://h/1", "p1.recent" to "http://s/1", "order_g:News" to "http://h/1",
            "p1.order_g:News" to "http://s/2", "p10.fav" to "http://x/1",
        )
        val (put, remove) = mergedProfilePrefs(all, listOf(Profile(0, ""), Profile(1, ""), Profile(10, "")))
        assertEquals("http://h/1\n" + sourceKey(1, "http://s/1"), put["recent"])
        assertEquals("http://h/1", all["order_g:News"]) // playlist 0's News keeps its own order
        assertEquals(sourceKey(1, "http://s/2"), put["order_g:" + sourceKey(1, "News")])
        assertEquals(sourceKey(10, "http://x/1"), put["fav"])
        assertEquals(setOf("p1.recent", "p1.order_g:News", "p10.fav"), remove)
    }

    @Test fun savedKeysOnlyMoveWithinTheirOwnPlaylist() { // Q8-1
        val a = sourceKey(1, "http://a/old?t=1")
        val ids = mapOf(a to ChannelId("bbc1", "BBC One"))
        val otherPlaylist = listOf(Channel(1, "BBC One", "http://b/bbc", tvgId = "bbc1", key = sourceKey(2, "http://b/bbc")))
        assertEquals(emptyMap<String, String>(), migratedKeys(listOf(a), otherPlaylist, ids)) // playlist 1 is off: keep the key
        val own = otherPlaylist + Channel(2, "BBC One", "http://a/new", tvgId = "bbc1", key = sourceKey(1, "http://a/new"))
        assertEquals(mapOf(a to sourceKey(1, "http://a/new")), migratedKeys(listOf(a), own, ids)) // a token in the path, both on
    }

    @Test fun theSameChannelIsLookedForInItsOwnPlaylist() { // Q8-2
        val old = Channel(1, "BBC One", "http://a/1", tvgId = "bbc1", key = sourceKey(1, "http://a/1"))
        val other = Channel(1, "BBC One", "http://b/1", tvgId = "bbc1", key = sourceKey(2, "http://b/1"))
        assertNull(sameChannel(listOf(other), old))
        val moved = old.copy(url = "http://a/2", key = sourceKey(1, "http://a/2"))
        assertEquals(moved, sameChannel(listOf(other, moved), old))
    }

    @Test fun everyPlaylistGetsItsFirstGuideLinkFirst() { // Q8-12
        val a = listOf("http://a/1.xml", "http://a/2.xml", "http://a/3.xml")
        val b = listOf("http://b/1.xml")
        assertEquals(listOf("http://a/1.xml", "http://b/1.xml", "http://a/2.xml"), epgUrlsFor(listOf(a, b), 3))
        assertEquals(listOf("http://a/1.xml", "http://b/1.xml"), epgUrlsFor(listOf(a, b), 2))
        assertEquals(listOf("http://a/1.xml"), epgUrlsFor(listOf(listOf("http://a/1.xml"), listOf("http://a/1.xml")), 5)) // shared link once
        assertEquals(emptyList<String>(), epgUrlsFor(listOf(emptyList(), emptyList()), 5))
    }
}
