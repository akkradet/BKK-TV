package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerTest {
    private val m60 = Mode(1, 1920, 1080, 60f)
    private val m50 = Mode(2, 1920, 1080, 50f)
    private val m5994 = Mode(3, 1920, 1080, 59.94f)
    private val m24 = Mode(4, 1920, 1080, 23.976f)
    private val m25 = Mode(5, 1920, 1080, 25f)
    private val uhd50 = Mode(6, 3840, 2160, 50f)
    private val tv = listOf(m60, m50, m5994, m24, m25, uhd50)

    @Test fun `25 fps takes 50 Hz over 25 Hz`() = assertEquals(m50, pickDisplayMode(tv, m60, 25f))
    @Test fun `50 fps takes 50 Hz`() = assertEquals(m50, pickDisplayMode(tv, m60, 50f))
    @Test fun `29_97 fps takes 59_94 Hz, not 60`() = assertEquals(m5994, pickDisplayMode(tv, m60, 29.97f))
    @Test fun `60 fps takes 60 Hz, not 59_94`() = assertEquals(m60, pickDisplayMode(tv, m50, 60f))
    @Test fun `film falls back to its own rate below 48 Hz`() = assertEquals(m24, pickDisplayMode(tv, m60, 23.976f))
    @Test fun `already right stays`() = assertNull(pickDisplayMode(tv, m50, 25f))
    @Test fun `unknown frame rate stays`() = assertNull(pickDisplayMode(tv, m60, -1f))
    @Test fun `no fitting mode stays`() = assertNull(pickDisplayMode(listOf(m60), m60, 25f))
    @Test fun `other resolutions are never picked`() = assertNull(pickDisplayMode(listOf(m60, uhd50), m60, 25f))

    @Test fun `buffer steps grow from short to long`() {
        val (s, n, l) = listOf(BUFFER_SHORT, BUFFER_NORMAL, BUFFER_LONG).map { bufferMs(it) }
        assert(s[1] < n[1] && n[1] < l[1]) { "max buffer must grow" }
        for (b in listOf(s, n, l)) assert(b[0] <= b[1] && b[2] <= b[0] && b[3] <= b[0]) { "min <= max, start and rebuffer <= min" }
    }
}
