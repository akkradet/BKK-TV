package com.bkktv.app

private const val B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

fun hexToBytes(hex: String): ByteArray? {
    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** base64url without padding (java.util.Base64 needs API 26, minSdk is 23). */
fun base64Url(b: ByteArray): String {
    val sb = StringBuilder()
    var i = 0
    while (i < b.size) {
        val n = (b[i].toInt() and 255 shl 16) or ((b.getOrElse(i + 1) { 0 }.toInt() and 255) shl 8) or (b.getOrElse(i + 2) { 0 }.toInt() and 255)
        val chars = minOf(b.size - i, 3) + 1
        for (j in 0 until chars) sb.append(B64URL[(n shr (18 - 6 * j)) and 63])
        i += 3
    }
    return sb.toString()
}

/**
 * ClearKey license JSON from a Kodi `license_key` value: "kid:key[,kid:key...]" (hex),
 * or an inline JSON document. Returns null for URLs or malformed input.
 */
fun clearKeyJson(licenseKey: String): String? {
    val v = licenseKey.trim()
    if (v.startsWith("{")) return v
    val keys = v.split(',').map { pair ->
        val (kid, k) = pair.trim().split(':', limit = 2).takeIf { it.size == 2 } ?: return null
        val kb = hexToBytes(kid.trim()) ?: return null
        val vb = hexToBytes(k.trim()) ?: return null
        if (kb.size != 16 || vb.size != 16) return null // 128-bit kid and key; also rejects ":"
        """{"kty":"oct","k":"${base64Url(vb)}","kid":"${base64Url(kb)}"}"""
    }
    if (keys.isEmpty()) return null
    return """{"keys":[${keys.joinToString(",")}],"type":"temporary"}"""
}

fun isUrl(s: String) = s.trim().let { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
