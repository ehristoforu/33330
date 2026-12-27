package dev.framecraft.app.xray

import java.util.Base64

internal object XrayLinkValidation {
    private val uuidRegex = Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")
    private val shortIdRegex = Regex("""^[0-9a-fA-F]{0,16}$""")
    private val pinRegex = Regex("""^([0-9a-fA-F]{2}[:-]?){32}$""")
    private val hexKeyRegex = Regex("""^[0-9a-fA-F]{64}$""")
    private val fingerprints = setOf("chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized")
    private val tlsFingerprints = fingerprints + setOf("randomizednoalpn", "unsafe", "hellogolang")
    private val singBoxFingerprints = setOf("chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized")
    private val encryptionModes = setOf("native", "xorpub", "random")
    private val encryptionRtts = setOf("1rtt", "0rtt")

    fun isUuid(value: String): Boolean = uuidRegex.matches(value.trim())

    fun realityFingerprint(raw: String): String {
        val value = raw.trim().lowercase()
        return if (value in fingerprints) value else "chrome"
    }

    fun tlsFingerprint(raw: String): String {
        val value = raw.trim().lowercase()
        return if (value in tlsFingerprints) value else ""
    }

    fun singBoxFingerprint(raw: String): String {
        val value = raw.trim().lowercase()
        return when {
            value in singBoxFingerprints -> value
            value == "randomizednoalpn" || value == "hellogolang" -> "randomized"
            else -> ""
        }
    }

    fun shortId(raw: String): String? {
        val value = raw.trim()
        if (!shortIdRegex.matches(value) || value.length % 2 != 0) return null
        return value
    }

    fun spiderX(raw: String): String {
        val value = raw.trim()
        return when {
            value.isEmpty() -> "/"
            value.startsWith("/") -> value
            else -> "/$value"
        }
    }

    fun decodeRawUrl(text: String): ByteArray? {
        if (text.isEmpty() || text.any { !(it.isLetterOrDigit() || it == '-' || it == '_') }) return null
        return runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()
    }

    fun realityPublicKey(raw: String): String? = raw.trim().takeIf { decodeRawUrl(it)?.size == 32 }

    fun mldsa65Verify(raw: String): String {
        val value = raw.trim()
        return if (value.isNotEmpty() && decodeRawUrl(value)?.size == 1952) value else ""
    }

    fun encryption(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value == "none") return "none"
        val parts = value.split('.')
        if (parts.size < 4 || parts[0] != "mlkem768x25519plus") return null
        if (parts[1] !in encryptionModes || parts[2] !in encryptionRtts) return null
        var keys = 0
        var inKeys = false
        for (index in 3 until parts.size) {
            val segment = parts[index]
            if (!inKeys && segment.length < 20) continue
            inKeys = true
            val size = decodeRawUrl(segment)?.size ?: return null
            if (size != 32 && size != 1184) return null
            keys++
        }
        return if (keys > 0) value else null
    }

    fun pinnedPeerCert(raw: String): String {
        val value = raw.trim()
        return if (value.isEmpty() || pinRegex.matches(value)) value else ""
    }

    fun echConfigList(raw: String): String {
        val value = raw.trim().replace("\r", "").replace("\n", "")
        if (value.isEmpty()) return ""
        val clean = value.trimEnd('=')
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val decoder = if (clean.any { it == '+' || it == '/' }) Base64.getDecoder() else Base64.getUrlDecoder()
        val decoded = runCatching { decoder.decode(padded) }.getOrNull()
        return if (decoded != null && decoded.isNotEmpty()) value else ""
    }

    fun wireguardKey(raw: String): Boolean {
        val value = raw.trim()
        if (hexKeyRegex.matches(value)) return true
        val clean = value.trimEnd('=')
        if (clean.isEmpty()) return false
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val decoder = if (clean.any { it == '+' || it == '/' }) Base64.getDecoder() else Base64.getUrlDecoder()
        return runCatching { decoder.decode(padded) }.getOrNull()?.size == 32
    }

    fun wireguardAddress(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        val address = value.substringBefore('/')
        val prefix = value.substringAfter('/', "")
        if (!isIp(address)) return false
        if (prefix.isEmpty()) return true
        val max = if (address.contains(':')) 128 else 32
        val number = prefix.toIntOrNull() ?: return false
        return number in 0..max
    }
}
