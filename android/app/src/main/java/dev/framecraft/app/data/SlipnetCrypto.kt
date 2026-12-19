package dev.framecraft.app.data

import dev.framecraft.app.BuildConfig
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object SlipnetCrypto {
    private const val VERSION: Byte = 0x01
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128
    private val KEY_REGEX = Regex("[0-9a-fA-F]{64}")

    class DecryptException(message: String) : IllegalArgumentException(message)

    fun configuredKey(): ByteArray? {
        val hex = BuildConfig.SLIPNET_CONFIG_ENCRYPTION_KEY.trim()
        if (!KEY_REGEX.matches(hex)) return null
        return ByteArray(32) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    fun isConfigured(): Boolean = configuredKey() != null

    fun decryptLink(raw: String, key: ByteArray? = configuredKey()): String {
        val trimmed = raw.trim()
        val scheme = trimmed.indexOf("://")
        val body = if (scheme >= 0) trimmed.substring(scheme + 3) else trimmed
        return decryptBody(body, key)
    }

    fun decryptBody(body: String, key: ByteArray?): String {
        if (body.isBlank()) throw DecryptException("slipnet-enc: пустые данные")
        if (key == null || key.size != 32) {
            throw DecryptException("slipnet-enc: ключ сборки CONFIG_ENCRYPTION_KEY не задан")
        }
        val data = decodeBase64Loose(body)
            ?: throw DecryptException("slipnet-enc: некорректный base64")
        if (data.isEmpty() || data[0] != VERSION) {
            throw DecryptException("slipnet-enc: неподдерживаемая версия формата")
        }
        if (data.size < 1 + IV_LENGTH + TAG_BITS / 8) {
            throw DecryptException("slipnet-enc: слишком короткие данные")
        }
        val iv = data.copyOfRange(1, 1 + IV_LENGTH)
        val ciphertext = data.copyOfRange(1 + IV_LENGTH, data.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            throw DecryptException("slipnet-enc: не удалось расшифровать (неверный ключ или повреждённые данные)")
        }
    }
}

internal fun decodeBase64Loose(s: String): ByteArray? {
    val clean = s.filterNot { it.isWhitespace() }
    if (clean.isEmpty()) return null
    val body = clean.trimEnd('=')
    if (body.isEmpty()) return null
    val padded = when (body.length % 4) {
        0 -> body
        2 -> "$body=="
        3 -> "$body="
        else -> return null
    }
    return runCatching { java.util.Base64.getUrlDecoder().decode(padded) }
        .recoverCatching { java.util.Base64.getDecoder().decode(padded) }
        .getOrNull()
}
