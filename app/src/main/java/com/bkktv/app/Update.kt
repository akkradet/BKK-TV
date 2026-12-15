package com.bkktv.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Where the app looks for a newer version: a small JSON file published with each release, e.g.
 * {"versionCode": 2, "versionName": "1.1", "apk": "https://…/bkktv-1.1.apk", "sha256": "…", "notes": "…"}.
 * A GitHub release of a public repository serves its asset at this "latest" address.
 */
const val UPDATE_URL = "https://github.com/akkradet/BKK-TV/releases/latest/download/update.json"
const val UPDATE_MAX_BYTES = 64L * 1024
const val APK_MAX_BYTES = 200L * 1024 * 1024
const val UPDATE_TIMEOUT_MS = 20_000L
const val APK_TIMEOUT_MS = 10 * 60_000L

data class UpdateInfo(val versionCode: Long, val versionName: String, val apk: String, val sha256: String, val notes: String)

private fun field(json: String, key: String): String? {
    val m = Regex(""""${Regex.escape(key)}"\s*:\s*(?:"((?:[^"\\]|\\.)*)"|(-?\d+))""").find(json) ?: return null
    m.groupValues[2].takeIf { it.isNotEmpty() }?.let { return it }
    return unescapeJson(m.groupValues[1])
}

private fun unescapeJson(s: String) = buildString {
    var i = 0
    while (i < s.length) {
        val c = s[i++]
        if (c != '\\' || i >= s.length) { append(c); continue }
        when (val e = s[i++]) {
            'n' -> append('\n'); 't' -> append('\t'); 'r' -> {}
            'u' -> if (i + 4 <= s.length) { s.substring(i, i + 4).toIntOrNull(16)?.let { append(it.toChar()) }; i += 4 }
            else -> append(e) // \" \\ \/
        }
    }
}

/**
 * The update file, a flat JSON object. Null when a field is missing or unsafe: the APK must be https and come with a
 * 64-hex SHA-256, which is checked after the download.
 */
fun parseUpdateInfo(json: String): UpdateInfo? {
    val code = field(json, "versionCode")?.toLongOrNull() ?: return null
    val apk = field(json, "apk")?.trim() ?: return null
    val sha = field(json, "sha256")?.trim()?.lowercase() ?: return null
    if (!apk.startsWith("https://", ignoreCase = true) || !Regex("[0-9a-f]{64}").matches(sha)) return null
    return UpdateInfo(code, field(json, "versionName").orEmpty().ifEmpty { code.toString() }, apk, sha, field(json, "notes").orEmpty())
}

fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

/** No release has published an update file yet (the address answers 404). */
class NoReleaseException : IOException("No release published")

suspend fun checkUpdate(url: String = UPDATE_URL): UpdateInfo {
    val info = try {
        fetch(url, UPDATE_MAX_BYTES, UPDATE_TIMEOUT_MS) { parseUpdateInfo(it.reader(Charsets.UTF_8).readText()) }
    } catch (e: IOException) {
        if (e.message == "HTTP 404") throw NoReleaseException() else throw e
    }
    return info ?: throw IOException("Bad update file")
}

/** Downloads the APK to [dest], hashing as it goes; the file is deleted unless its SHA-256 matches. */
suspend fun downloadApk(info: UpdateInfo, dest: File) {
    val md = MessageDigest.getInstance("SHA-256")
    try {
        fetch(info.apk, APK_MAX_BYTES, APK_TIMEOUT_MS) { input ->
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n); out.write(buf, 0, n) }
            }
        }
        if (hex(md.digest()) != info.sha256) throw ChecksumException()
    } catch (e: Throwable) {
        withContext(Dispatchers.IO) { dest.delete() }
        throw e
    }
}

class ChecksumException : IOException("Checksum mismatch")
