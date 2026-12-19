package dev.framecraft.app

import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.dns.DnsAutoKeys
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SlipnetEncTest {
    private val keyHex = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    private val key = keyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun encrypt(
        plain: String,
        keyBytes: ByteArray = key,
        version: Byte = 0x01,
        iv: ByteArray = ByteArray(12) { (it + 1).toByte() },
    ): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val blob = ByteArray(1 + iv.size + ciphertext.size)
        blob[0] = version
        System.arraycopy(iv, 0, blob, 1, iv.size)
        System.arraycopy(ciphertext, 0, blob, 1 + iv.size, ciphertext.size)
        return Base64.getEncoder().encodeToString(blob)
    }

    private fun fields(
        type: String = "dnstt_ssh",
        visibleResolvers: String = "1.1.1.1:53:0",
        hiddenResolvers: String = "9.9.9.9:53:1,8.8.8.8:53:0",
        hidden: Boolean = true,
    ): MutableList<String> = MutableList(80) { "" }.apply {
        this[0] = "30"
        this[1] = type
        this[2] = "enc node"
        this[3] = "e.example.com"
        this[4] = visibleResolvers
        this[6] = "5000"
        this[7] = "bbr"
        this[11] = "b".repeat(64)
        this[12] = "socksuser"
        this[13] = "sockspass"
        this[15] = "sshuser"
        this[16] = "sshpass"
        this[17] = "2222"
        this[19] = "ssh.example.com"
        this[22] = "udp"
        this[24] = Base64.getEncoder().encodeToString("PRIVATE KEY DATA".toByteArray())
        this[31] = "1"
        this[32] = "salt:hash"
        this[33] = "9999999999999"
        this[34] = "0"
        this[35] = "other-device"
        this[36] = if (hidden) "1" else "0"
        this[37] = hiddenResolvers
    }

    private fun plainLink(type: String = "dnstt_ssh"): String {
        val body = fields(type, visibleResolvers = "2.188.21.20:53:0", hidden = false).joinToString("|")
        return "slipnet://" + Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray())
    }

    private fun encLink(fields: List<String> = fields()): String =
        "slipnet-enc://" + encrypt(fields.joinToString("|"))

    @Test
    fun decryptsSlipnetEncWithHiddenResolversAndSshBackend() {
        val link = encLink()
        val profile = LinkParser.parse(link, key)
        assertEquals("slipnet", profile.protocol)
        assertEquals("e.example.com", profile.server.host)
        assertEquals("enc node", profile.name)
        val cfg = JSONObject(profile.carrierConfig)
        assertEquals("dnstt", cfg.getString("type"))
        val resolvers = cfg.getJSONArray("resolvers")
        assertEquals(2, resolvers.length())
        assertEquals("9.9.9.9", resolvers.getString(0))
        assertEquals("8.8.8.8", resolvers.getString(1))
        val backend = cfg.getJSONObject("backend")
        assertEquals("ssh", backend.getString("type"))
        assertEquals("sshuser", backend.getString("user"))
        assertEquals("sshpass", backend.getString("password"))
        assertEquals("PRIVATE KEY DATA", backend.getString("pk"))
    }

    @Test
    fun hiddenResolversFallBackToVisibleWhenEmpty() {
        val list = fields(hiddenResolvers = "").apply { this[4] = "3.3.3.3:53:0" }
        val profile = LinkParser.parse(encLink(list), key)
        val resolvers = JSONObject(profile.carrierConfig).getJSONArray("resolvers")
        assertEquals(1, resolvers.length())
        assertEquals("3.3.3.3", resolvers.getString(0))
    }

    @Test
    fun decryptsSlipstreamProfile() {
        val link = encLink(fields(type = "ss", hidden = false, visibleResolvers = "9.9.9.9:53:1"))
        val cfg = JSONObject(LinkParser.parse(link, key).carrierConfig)
        assertEquals("slipstream", cfg.getString("type"))
        assertTrue(cfg.getBoolean("authoritative"))
        assertEquals(5000, cfg.getInt("keep_alive_interval"))
        assertEquals("socks", cfg.getJSONObject("backend").getString("type"))
        assertEquals("socksuser", cfg.getJSONObject("backend").getString("user"))
    }

    @Test
    fun decryptFailuresAreExplicitAndDoNotLeakData() {
        val body = encrypt("secret-profile").substringAfter("://")
        val wrong = ByteArray(32) { 7 }
        val wrongRes = runCatching { SlipnetCrypto.decryptBody(body, wrong) }
        assertTrue(wrongRes.exceptionOrNull() is SlipnetCrypto.DecryptException)
        assertTrue(wrongRes.exceptionOrNull()?.message.orEmpty().contains("не удалось расшифровать"))
        assertTrue(!wrongRes.exceptionOrNull()?.message.orEmpty().contains("secret-profile"))

        val noKey = runCatching { SlipnetCrypto.decryptBody(body, null) }
        assertTrue(noKey.exceptionOrNull()?.message.orEmpty().contains("CONFIG_ENCRYPTION_KEY"))

        val badVersion = runCatching { SlipnetCrypto.decryptBody(encrypt("x", version = 0x02), key) }
        assertTrue(badVersion.exceptionOrNull()?.message.orEmpty().contains("версия"))

        val short = runCatching {
            SlipnetCrypto.decryptBody(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)), key)
        }
        assertTrue(short.exceptionOrNull()?.message.orEmpty().contains("короткие"))

        val badB64 = runCatching { SlipnetCrypto.decryptBody("%%%", key) }
        assertTrue(badB64.exceptionOrNull()?.message.orEmpty().contains("base64"))
    }

    @Test
    fun autoKeysDecryptSlipnetEncWhenKeyAvailable() {
        val enc = encLink()
        val plain = plainLink()
        val withKey = DnsAutoKeys.parseLinks(listOf(enc, plain), key)
        assertEquals(2, withKey.keys.size)
        assertEquals(0, withKey.skippedLocked)
        assertEquals(setOf("slipnet"), withKey.profiles.map { it.protocol }.toSet())
        assertEquals(
            listOf("slipnet", "slipnet"),
            withKey.profiles.map { it.protocol },
        )

        val withoutKey = DnsAutoKeys.parseLinks(listOf(enc, plain), null)
        assertEquals(1, withoutKey.keys.size)
        assertEquals(1, withoutKey.skippedLocked)

        val wrongKey = DnsAutoKeys.parseLinks(listOf(enc, plain), ByteArray(32) { 7 })
        assertEquals(1, wrongKey.keys.size)
        assertEquals(1, wrongKey.skippedLocked)
    }
}
