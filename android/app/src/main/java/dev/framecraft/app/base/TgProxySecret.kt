package dev.framecraft.app.base

import java.security.SecureRandom

object TgProxySecret {
    private val rawRegex = Regex("^[0-9a-f]{32}$")
    private val ddRegex = Regex("^dd[0-9a-f]{32}$")
    private val eeRegex = Regex("^ee[0-9a-f]{32}[0-9a-f]+$")

    fun normalize(raw: String): String? {
        val clean = raw.trim().lowercase()
        return when {
            ddRegex.matches(clean) -> clean
            eeRegex.matches(clean) -> clean
            rawRegex.matches(clean) -> "dd$clean"
            else -> null
        }
    }

    fun valid(secret: String): Boolean = normalize(secret) != null

    fun generate(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return "dd" + bytes.joinToString("") { "%02x".format(it) }
    }
}
