package dev.framecraft.app

import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyBuilder
import dev.framecraft.app.base.BaseToml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test
    fun jsonExportImportRoundTrips() {
        val list = listOf(
            BaseStrategy(
                id = "json-1",
                name = "JSON",
                description = "desc",
                tags = listOf("tls", "youtube"),
                protocol = "tls",
                sni = "www.youtube.com",
                domains = listOf("youtube.com"),
                ports = listOf(443),
                weight = 5,
                args = listOf("-s1+s", "--mss", "1200"),
                enabled = false,
            ),
            BaseStrategy(id = "json-2", name = "Second", args = listOf("-d3+s")),
        )
        val json = BaseStrategies.exportJson(list)
        val back = BaseStrategies.importJson(json)
        assertEquals(list, back)
        assertTrue(BaseStrategies.importJson("broken").isEmpty())
    }

    @Test
    fun jsonImportAcceptsStringArgsAndSkipsInvalid() {
        val json = """[{"id":"a","name":"A","args":"-s1+h -d3+s"},{"name":"no-id"},{"id":"b","args":["-d1+s"]}]"""
        val back = BaseStrategies.importJson(json)
        assertEquals(listOf("a", "b"), back.map { it.id })
        assertEquals(listOf("-s1+h", "-d3+s"), back[0].args)
        assertEquals("A", back[0].name)
    }

    @Test
    fun splitArgsHandlesQuotes() {
        assertEquals(listOf("-s1+h", "--comment", "hello world", "-d3+s"), BaseStrategies.splitArgs("-s1+h --comment \"hello world\" -d3+s"))
    }

    @Test
    fun builtinStrategyFilesValidateAndCoverOperatorsAndNetworks() {
        val dir = listOf(File("../../toml"), File("../toml"), File("toml"))
            .firstOrNull { it.isDirectory }
        assertTrue("toml directory not found", dir != null)
        val files = dir!!.listFiles { file -> file.isFile && file.name.endsWith(".toml") }
            ?.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: Int.MAX_VALUE }
            .orEmpty()
        assertTrue(files.size >= 41)
        files.forEach { file -> assertTrue(file.name, Regex("\\d+\\.toml").matches(file.name)) }
        val all = files.flatMap { BaseStrategies.parseToml(it.readText()) }
        assertEquals(files.size, all.size)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(files.map { it.nameWithoutExtension }.toSet(), all.map { it.name }.toSet())
        val preserved = listOf(
            "real-01-universal-cascade",
            "real-05-mobile-anchors",
            "real-09-youtube-disorder-ttl2",
            "real-24-light-fast",
            "flowseal-universal",
            "flowseal-youtube-rcvbuf",
            "multittl-cascade",
            "flowseal-http-mobile",
        )
        val ids = all.map { it.id }.toSet()
        preserved.forEach { assertTrue(it, it in ids) }
        all.forEach { strategy ->
            val validation = BaseStrategyBuilder.validateTokens(strategy.args)
            assertTrue("${strategy.id}: ${validation.errors}", validation.ok)
            assertTrue(strategy.id, strategy.name.isNotBlank())
            assertTrue(strategy.id, strategy.description.isBlank())
            assertTrue(strategy.id, strategy.weight > 0)
        }
        val tags = all.flatMap { it.tags }.toSet()
        val coverage = listOf(
            "mts", "megafon", "tele2", "beeline", "rostelecom", "operator",
            "wifi", "mobile", "lte", "5g", "weak", "ethernet",
            "16kb", "pq-tls", "http", "quic", "circular", "no-oob", "chameleon", "mss",
        )
        coverage.forEach { assertTrue(it, it in tags) }
    }
}
