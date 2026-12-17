package com.bkktv.app

/**
 * Settings backup: every preference but the PIN (all playlists, favorites, order, hidden, locks, DNS…) as text, one
 * "type<TAB>key<TAB>value" line each after a header line, with \\ \n \t \r escaped. Plain text so it can be checked
 * and moved by hand; it contains the playlist URLs, so whoever has the file has the logins in them.
 */
const val BACKUP_HEADER = "bkktv-backup 1"
const val BACKUP_MAX_ENTRIES = 5000

/**
 * The PIN and the Settings lock belong to the device: a backup never carries them (S7-1: a 4-digit PIN's salted hash
 * is cracked offline in an instant) and a restore never changes them, so editing a backup cannot remove the PIN.
 */
val DEVICE_ONLY_KEYS = setOf("pin_hash", "pin_salt", "lock_settings")

/** The preferences that go into a backup. */
fun backupPrefs(all: Map<String, *>): Map<String, *> = all.filterKeys { it !in DEVICE_ONLY_KEYS }

/** The preferences after restoring [backup] on a device that has [current]: the backup's, plus this device's PIN. */
fun restoredPrefs(backup: Map<String, Any>, current: Map<String, *>): Map<String, Any> =
    backup.filterKeys { it !in DEVICE_ONLY_KEYS } +
        current.filterKeys { it in DEVICE_ONLY_KEYS }.mapNotNull { (k, v) -> v?.let { k to it } }

private fun esc(s: String) = buildString(s.length) {
    for (c in s) when (c) { '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t"); '\r' -> append("\\r"); else -> append(c) }
}

private fun unesc(s: String) = buildString(s.length) {
    var i = 0
    while (i < s.length) {
        val c = s[i++]
        if (c != '\\' || i >= s.length) { append(c); continue }
        when (val e = s[i++]) { 'n' -> append('\n'); 't' -> append('\t'); 'r' -> append('\r'); else -> append(e) }
    }
}

/** Preferences to backup text; values of other types (string sets) are skipped, the app does not use them. */
fun encodeBackup(prefs: Map<String, *>): String = buildString {
    append(BACKUP_HEADER).append('\n')
    for ((k, v) in prefs.toSortedMap()) {
        val t = when (v) { is String -> "s"; is Int -> "i"; is Long -> "l"; is Boolean -> "b"; is Float -> "f"; else -> continue }
        append(t).append('\t').append(esc(k)).append('\t').append(esc(v.toString())).append('\n')
    }
}

/** Backup text to preferences, or null when it is not a BKK TV backup or a line is broken. */
fun decodeBackup(text: String): Map<String, Any>? {
    val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").split('\n').filter { it.isNotEmpty() }
    if (lines.firstOrNull()?.trim() != BACKUP_HEADER || lines.size - 1 > BACKUP_MAX_ENTRIES) return null
    val out = LinkedHashMap<String, Any>()
    for (l in lines.drop(1)) {
        val f = l.split('\t')
        if (f.size != 3) return null
        val k = unesc(f[1]); val v = unesc(f[2])
        if (k.isEmpty()) return null
        out[k] = when (f[0]) {
            "s" -> v
            "i" -> v.toIntOrNull() ?: return null
            "l" -> v.toLongOrNull() ?: return null
            "b" -> v.toBooleanStrictOrNull() ?: return null
            "f" -> v.toFloatOrNull() ?: return null
            else -> return null
        }
    }
    return out
}

/** The text of the multipart/form-data field [field] (a file upload), or null. */
fun multipartField(body: String, contentType: String?, field: String): String? {
    val boundary = contentType?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("boundary=", ignoreCase = true) }
        ?.substringAfter('=')?.trim('"')?.takeIf { it.isNotEmpty() } ?: return null
    for (part in body.split("--$boundary")) {
        val head = part.substringBefore("\r\n\r\n", "")
        if (head.isEmpty() || !Regex("""name="${Regex.escape(field)}"""").containsMatchIn(head)) continue
        return part.substringAfter("\r\n\r\n").removeSuffix("\r\n")
    }
    return null
}

const val ASPECT_FIT = 0 // whole picture, bars if the shapes differ
const val ASPECT_ZOOM = 1 // fills the screen, crops the edges
const val ASPECT_STRETCH = 2 // fills the screen, distorts
