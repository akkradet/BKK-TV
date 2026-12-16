package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class BackupTest {
    private val pin = mapOf("pin_hash" to "abc", "pin_salt" to "salt", "lock_settings" to true)

    @Test fun backupLeavesThePinOut() {
        val all = mapOf("playlist" to "http://x/a.m3u", "dns" to 1) + pin
        val text = encodeBackup(backupPrefs(all))
        for (k in DEVICE_ONLY_KEYS) assertFalse(k, text.contains(k))
        assertEquals(mapOf("playlist" to "http://x/a.m3u", "dns" to 1), decodeBackup(text))
    }

    @Test fun restoreKeepsThisDevicesPin() {
        // S7-1: a backup edited to drop the PIN, or carrying someone else's, does not change this device's PIN
        val file = mapOf("playlist" to "http://x/a.m3u", "pin_hash" to "other", "lock_settings" to false)
        val current = mapOf("playlist" to "http://old/b.m3u", "fav" to "k") + pin
        assertEquals(mapOf("playlist" to "http://x/a.m3u") + pin, restoredPrefs(file, current))
    }

    @Test fun restoreOnADeviceWithoutPinSetsNone() {
        assertEquals(mapOf("dns" to 2), restoredPrefs(mapOf("dns" to 2) + pin, mapOf("dns" to 0)))
    }
}

class StringsTest {
    /** Each string's name and its placeholders (%1$d, %2$s…). */
    private fun strings(dir: String): Map<String, Set<String>> {
        val f = listOf(File("src/main/res/$dir/strings.xml"), File("app/src/main/res/$dir/strings.xml")).first { it.exists() }
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
            .associate { m -> m.groupValues[1] to Regex("""%\d+\$[a-z]""").findAll(m.groupValues[2]).map { it.value }.toSet() }
    }

    @Test fun thaiAndEnglishHaveTheSameStrings() {
        val en = strings("values"); val th = strings("values-th")
        assertEquals("only in values/", emptySet<String>(), en.keys - th.keys)
        assertEquals("only in values-th/", emptySet<String>(), th.keys - en.keys)
        assertEquals("placeholders differ", emptyMap<String, Set<String>>(), en.filter { (k, v) -> th[k] != v })
    }
}
