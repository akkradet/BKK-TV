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
        assertEquals("News", groupLabel("News", several = false) { names.getValue(it) })
        assertEquals("Football", groupLabel(sourceKey(1, "Football"), several = false) { names.getValue(it) })
        assertEquals("Home: News", groupLabel("News", several = true) { names.getValue(it) })
        assertEquals("Sport: Football", groupLabel(sourceKey(1, "Football"), several = true) { names.getValue(it) })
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
}
