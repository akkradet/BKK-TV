package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayTest {
    @Test fun emptyPlaylistOpensSettings() =
        assertEquals(Overlay.Settings, overlayForEmptyPlaylist(Overlay.None, settingsLocked = false))

    @Test fun emptyPlaylistLeavesTheLinkDialogOpen() = // openProfile() opened it before the load finished
        assertNull(overlayForEmptyPlaylist(Overlay.Url, settingsLocked = false))

    @Test fun emptyPlaylistDoesNotOpenALockedSettings() = // S7-2
        assertNull(overlayForEmptyPlaylist(Overlay.None, settingsLocked = true))
}
