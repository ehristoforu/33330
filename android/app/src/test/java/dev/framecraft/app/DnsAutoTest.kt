package dev.framecraft.app

import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.Profile
import dev.framecraft.app.dns.DnsAutoKeys
import dev.framecraft.app.dns.DnsRouter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DnsAutoTest {
    private fun b64(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun slipnetLink(type: String = "dnstt_ssh"): String {
        val fields = MutableList(50) { "" }
        fields[0] = "17"
        fields[1] = type
        fields[2] = "node"
        fields[3] = "t.example.com"
        fields[4] = "2.188.21.20:53:0,1.1.1.1:53:1"
        fields[6] = "5000"
        fields[7] = "bbr"
        fields[11] = "a".repeat(64)
        fields[12] = "socksuser"
        fields[13] = "sockspass"
        fields[15] = "sshuser"
        fields[16] = "sshpass"
        fields[22] = "udp"
        return "slipnet://" + b64(fields.joinToString("|"))
    }

    private fun whiteLink(scheme: String, importType: String, domain: String): String {
        val json = JSONObject()
            .put("schema", "whitedns.profile")
            .put("import_type", importType)
            .put(
                "profile",
                JSONObject()
                    .put("name", "$importType node")
                    .put(
                        "server",
                        JSONObject()
                            .put("domain", domain)
                            .put("encryption_key", "key123")
                            .put("encryption_method", 1),
                    ),
            )
        return "$scheme://" + b64(json.toString())
    }

    @Test
    fun parsesSlipnetResolversAndBackend() {
        val profile = LinkParser.parse(slipnetLink())
        assertEquals("slipnet", profile.protocol)
        assertEquals("t.example.com", profile.server.host)
        val cfg = JSONObject(profile.carrierConfig)
        assertEquals("dnstt", cfg.getString("type"))
        val resolvers = cfg.getJSONArray("resolvers")
        assertEquals(2, resolvers.length())
        assertEquals("2.188.21.20", resolvers.getString(0))
        assertEquals("1.1.1.1", resolvers.getString(1))
        assertEquals("ssh", cfg.getJSONObject("backend").getString("type"))
        assertEquals("sshuser", cfg.getJSONObject("backend").getString("user"))
        assertEquals("sshpass", cfg.getJSONObject("backend").getString("password"))
    }

    @Test
    fun slipnetEncIsRejectedWithClearError() {
        val key: ByteArray? = null
        val res = runCatching { LinkParser.parse("slipnet-enc://AAAA", key) }
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("slipnet-enc"))
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("CONFIG_ENCRYPTION_KEY"))
    }

    @Test
    fun extractsStructuredKeysAndSkipsLocked() {
        val slip = slipnetLink()
        val cotten = whiteLink("cottendns", "cottendns", "c.example.com")
        val storm = whiteLink("stormdns", "stormdns", "s.example.com")
        val master = whiteLink("dns", "masterdns", "m.example.com")
        val text = """
            prose stormdns://` links
            $slip
            slipnet-enc://AAAA
            $cotten
            $storm
            $master
            $slip
        """.trimIndent()
        val parsed = DnsAutoKeys.parseText(text, null)
        assertEquals(4, parsed.keys.size)
        assertEquals(1, parsed.skippedLocked)
        assertEquals(4, parsed.profiles.size)
        assertEquals(
            setOf("slipnet", "cottendns", "stormdns", "masterdns"),
            parsed.profiles.map { it.protocol }.toSet(),
        )
        assertEquals(parsed.keys.size, parsed.keys.distinct().size)
        assertEquals(parsed.keys, DnsAutoKeys.parseText(text, null).keys)
    }

    @Test
    fun extractsBase64WrappedFeed() {
        val body = "${slipnetLink()}\n${whiteLink("cottendns", "cottendns", "c.example.com")}"
        val encoded = Base64.getEncoder().encodeToString(body.toByteArray(Charsets.UTF_8))
        val parsed = DnsAutoKeys.parseText(encoded)
        assertEquals(2, parsed.keys.size)
        assertEquals(setOf("slipnet", "cottendns"), parsed.profiles.map { it.protocol }.toSet())
    }

    @Test
    fun routerOrdersCandidatesForReconnectAndRotation() {
        val a = Profile(id = "a", protocol = "dnstt")
        val b = Profile(id = "b", protocol = "cottendns")
        val c = Profile(id = "c", protocol = "nostr")
        val items = listOf(a, b, c)
        assertEquals(listOf("b", "a", "c"), DnsRouter.order(items, "", "b").map { it.id })
        assertEquals(listOf("a", "b", "c"), DnsRouter.order(items, "", "z").map { it.id })
        assertEquals(listOf("b", "c", "a"), DnsRouter.order(items, "a", "").map { it.id })
        assertEquals(listOf("c", "a", "b"), DnsRouter.order(items, "b", "").map { it.id })
        assertEquals(listOf("a", "b", "c"), DnsRouter.order(items, "c", "").map { it.id })
        assertEquals(listOf("a", "c"), DnsRouter.order(listOf(a, c), "b", "").map { it.id })
        assertEquals(listOf("a"), DnsRouter.order(listOf(a), "a", "").map { it.id })
    }

    @Test
    fun prioritizesSlipnetKeysOverSharedDns() {
        val text = """
            ${slipnetLink("dnstt_ssh")}
            ${whiteLink("cottendns", "cottendns", "c.example.com")}
        """.trimIndent()
        val parsed = DnsAutoKeys.parseText(text, null)
        assertEquals(listOf("slipnet", "cottendns"), parsed.profiles.map { it.protocol })
    }

    @Test
    fun resolverPoolDropsPrivateAndKeepsFallbacks() {
        val merged = dev.framecraft.app.carrier.DnsResolverPool.merge(
            listOf("10.0.0.1", "udp://8.8.4.4", "1.2.3.4:5353"),
            listOf("192.168.1.1"),
            "dnstt",
            emptyList(),
        )
        assertEquals(listOf("8.8.4.4", "1.2.3.4:5353", "1.1.1.1", "8.8.8.8", "9.9.9.9", "77.88.8.8"), merged)
        assertEquals("8.8.8.8:53", dev.framecraft.app.carrier.DnsResolverPool.normalize("udp://8.8.8.8:53"))
        assertEquals(null, dev.framecraft.app.carrier.DnsResolverPool.normalize("10.44.137.4:53"))
        assertEquals("tls://dns.example:853", dev.framecraft.app.carrier.DnsResolverPool.normalize("tls://dns.example:853"))
        val soar = dev.framecraft.app.carrier.DnsResolverPool.merge(
            listOf("8.8.8.8", "https://dns.example/dns-query"),
            listOf("192.168.3.1"),
            "soar",
            emptyList(),
        )
        assertTrue(soar.contains("8.8.8.8"))
        assertTrue(soar.contains("192.168.3.1"))
        assertTrue(soar.none { it.contains("://") })
        assertEquals("1.1.1.1:5353", dev.framecraft.app.carrier.SoarConfig.normalizeResolver("udp://1.1.1.1:5353"))
        assertEquals(null, dev.framecraft.app.carrier.SoarConfig.normalizeResolver("10.0.0.0/8"))
        val white = dev.framecraft.app.carrier.DnsResolverPool.merge(
            listOf("1.1.1.1"),
            emptyList(),
            "cottendns",
            listOf("2.2.2.2", "10.0.0.1"),
        )
        assertTrue(white.contains("2.2.2.2"))
        assertTrue(white.indexOf("1.1.1.1") < white.indexOf("2.2.2.2"))
    }
}
