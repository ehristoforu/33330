package dev.framecraft.app

import dev.framecraft.app.data.DnsSubscriptions
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DnsSubscriptionsTest {
    private fun b64(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun key(id: String, name: String, domain: String): String {
        val payload = JSONObject()
            .put("schema", "whitedns.profile")
            .put("import_type", "cottendns")
            .put(
                "profile",
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("resolvers", JSONArray().put("8.8.8.8"))
                    .put(
                        "server",
                        JSONObject()
                            .put("domain", domain)
                            .put("encryption_key", "0123456789abcdef0123456789abcdef"),
                    ),
            )
        return "cottendns://" + b64(payload.toString())
    }

    @Test
    fun canonicalUrlNormalizesAndEnforcesHttps() {
        assertEquals("https://example.com/path?x=1", DnsSubscriptions.canonicalUrl("HTTPS://Example.COM:443/path?x=1", false))
        assertEquals("http://example.com/", DnsSubscriptions.canonicalUrl("http://example.com", true))
        assertEquals("https://example.com:8443/", DnsSubscriptions.canonicalUrl("https://example.com:8443", false))
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.canonicalUrl("http://example.com/sub", false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.canonicalUrl("ftp://example.com/sub", true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.canonicalUrl("https://user:pass@example.com/sub", false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.canonicalUrl("https://example.com/sub#frag", false)
        }
        assertEquals(DnsSubscriptions.subscriptionId("https://example.com/a"), DnsSubscriptions.subscriptionId("https://example.com/a"))
        assertNotEquals(DnsSubscriptions.subscriptionId("https://example.com/a"), DnsSubscriptions.subscriptionId("https://example.com/b"))
        assertTrue(DnsSubscriptions.maskUrl("https://example.com/sub/secret-token").contains("example.com"))
        assertTrue(!DnsSubscriptions.maskUrl("https://example.com/sub/secret-token").contains("secret-token"))
    }

    @Test
    fun parsePlainSubscriptionWithTitleHeadersAndStableIds() {
        val body = listOf(
            "# My DNS",
            key("p1", "One", "one.example"),
            key("p2", "Two", "two.example"),
        ).joinToString("\n")
        val headers = mapOf(
            "Subscription-Userinfo" to "upload=100; download=200; total=1000; expire=1893456000",
            "Profile-Update-Interval" to "24",
        )
        val first = DnsSubscriptions.parseDocument("https://example.com/sub.txt", body, headers, false, now = 1000L)
        assertEquals("My DNS", first.source.name)
        assertEquals(2, first.profiles.size)
        assertEquals("subdns-", first.profiles[0].id.take(7))
        assertEquals(24, first.source.intervalHours)
        assertEquals(100L, first.source.uploadBytes)
        assertEquals(200L, first.source.downloadBytes)
        assertEquals(1000L, first.source.totalBytes)
        assertEquals(1893456000000L, first.source.expiresAtMs)
        assertEquals(1000L, first.source.updatedAtMs)
        assertEquals(first.profiles.map { it.id }, first.source.profileIds)
        assertEquals("cottendns", first.profiles[0].protocol)
        assertEquals("one.example", first.profiles[0].server.host)

        val second = DnsSubscriptions.parseDocument("https://example.com/sub.txt", body, emptyMap(), false, now = 2000L)
        assertEquals(first.profiles.map { it.id }, second.profiles.map { it.id })
        assertTrue(!DnsSubscriptions.dueForUpdate(first.source, 1000L + 23 * 3_600_000L))
        assertTrue(DnsSubscriptions.dueForUpdate(first.source, 1000L + 24 * 3_600_000L))
        assertTrue(!DnsSubscriptions.dueForUpdate(first.source.copy(autoUpdate = false), 1000L + 100 * 3_600_000L))
    }

    @Test
    fun parseBase64SubscriptionAndRejectInvalidDocuments() {
        val plain = "#\n" + key("p1", "One", "one.example") + "\n" + key("p2", "Two", "two.example")
        val encoded = Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))
        val parsed = DnsSubscriptions.parseDocument("https://example.com/b64", encoded, emptyMap(), false)
        assertEquals(2, parsed.profiles.size)
        assertTrue(parsed.source.name.startsWith("Подписка "))
        assertEquals(12, parsed.source.intervalHours)

        val duplicate = key("p1", "One", "one.example") + "\n" + key("p1", "One", "one.example")
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.parseDocument("https://example.com/dup", duplicate, emptyMap(), false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.parseDocument("https://example.com/empty", "   ", emptyMap(), false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.parseDocument("https://example.com/bad", "*** not base64 ***", emptyMap(), false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.parseDocument("https://example.com/non-dns", "framecraft://abcdef", emptyMap(), false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DnsSubscriptions.parseDocument("http://example.com/http", key("p1", "One", "one.example"), emptyMap(), false)
        }
    }
}
