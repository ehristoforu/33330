package dev.framecraft.app

import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseToml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseStrategiesFormatTest {
    @Test
    fun formatTomlRoundTripsThroughParser() {
        val s = BaseStrategy(
            id = "my-strategy",
            name = "Моя \"стратегия\"",
            description = "тест",
            tags = listOf("tls", "youtube"),
            protocol = "tls",
            sni = "www.google.com",
            domains = listOf("youtube.com"),
            ports = listOf(443),
            weight = 15,
            args = listOf("-s1+h", "-d3+s", "--fake-data2", "{blob:tls_google}"),
            enabled = false,
        )
        val toml = BaseStrategies.formatToml(s)
        @Suppress("UNCHECKED_CAST")
        val entries = BaseToml.parse(toml)["strategy"] as List<Map<String, Any>>
        assertEquals(1, entries.size)
        val e = entries[0]
        assertEquals("my-strategy", e["id"])
        assertEquals("Моя \"стратегия\"", e["name"])
        assertEquals("tls", e["protocol"])
        assertEquals("www.google.com", e["sni"])
        assertEquals(15L, e["weight"])
        assertEquals(false, e["enabled"])
        assertEquals(listOf("-s1+h", "-d3+s", "--fake-data2", "{blob:tls_google}"), (e["args"] as List<*>).map { it.toString() })
        assertEquals(listOf("tls", "youtube"), (e["tags"] as List<*>).map { it.toString() })
        assertEquals(listOf("youtube.com"), (e["domains"] as List<*>).map { it.toString() })
        assertEquals(listOf(443L), (e["ports"] as List<*>).map { it.toString().toLong() })
        assertTrue(toml.contains("[[strategy]]"))
    }
}
