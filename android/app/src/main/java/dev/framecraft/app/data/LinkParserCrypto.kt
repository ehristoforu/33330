package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun decodeLinkBase64(raw: String): ByteArray {
    val clean = raw.trim().replace("\n", "").replace("\r", "").replace(" ", "").trimEnd('=')
    require(clean.isNotEmpty()) { "empty base64 payload" }
    require(clean.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '+' || it == '/' }) {
        "invalid base64 payload"
    }
    val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
    return runCatching { java.util.Base64.getUrlDecoder().decode(padded) }
        .recoverCatching { java.util.Base64.getDecoder().decode(padded) }
        .getOrThrow()
}

internal fun inflateAny(blob: ByteArray): ByteArray? {
    for (nowrap in booleanArrayOf(true, false)) {
        val inflater = Inflater(nowrap)
        try {
            inflater.setInput(blob)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (!inflater.finished() && total < (1 shl 20)) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    continue
                }
                out.write(buf, 0, n)
                total += n
            }
            if (out.size() > 0 && inflater.finished()) return out.toByteArray()
        } catch (_: Exception) {
        } finally {
            inflater.end()
        }
    }
    return null
}

internal fun decryptCipherBody(body: String, seed: String): String? {
    val blob = b64dSafe(body) ?: return null
    if (blob.size < 28) return null
    return runCatching {
        val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob, 0, 12))
        String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
    }.getOrNull()
}

internal fun parseHashes(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split('+').mapNotNull { part ->
        val v = decodeComponent(part).substringAfterLast("join/").substringBefore('?').substringBefore('#').trim('/')
        v.takeIf { it.length >= 16 && it.none(Char::isWhitespace) }
    }.distinct()
}

internal fun parseQuery(raw: String): Map<String, String> {
    val result = linkedMapOf<String, String>()
    val text = raw.replace("&amp;", "&")
    for (part in text.split(Regex("[&;]"))) {
        if (part.isBlank()) continue
        val at = part.indexOf('=')
        if (at <= 0) continue
        val key = decodeComponent(part.substring(0, at))
        val value = part.substring(at + 1)
        if (key.isNotBlank()) result[key] = value
    }
    return result
}

internal fun decodeComponent(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

internal fun splitHostPort(s: String, defaultPort: Int): Pair<String, Int> {
    val t = s.trim()
    if (t.isEmpty()) return "" to defaultPort
    if (t.startsWith("[")) {
        val end = t.indexOf(']')
        if (end > 0) {
            val host = t.substring(1, end)
            val port = t.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return host to port
        }
    }
    val colon = t.lastIndexOf(':')
    if (colon > 0 && t.indexOf(':') == colon) {
        val port = t.substring(colon + 1).toIntOrNull()
        if (port != null) return t.substring(0, colon) to port
    }
    return t to defaultPort
}

private fun b64e(b: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b)

private fun b64decodeLoose(s: String): ByteArray? = decodeBase64Loose(s)

private fun b64d(s: String): ByteArray =
    b64decodeLoose(s) ?: throw IllegalArgumentException("invalid base64")

internal fun b64dSafe(s: String): ByteArray? = b64decodeLoose(s)
