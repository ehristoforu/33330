package dev.framecraft.app

import dev.framecraft.app.connect.CircuitBreaker
import dev.framecraft.app.connect.DohFailover
import dev.framecraft.app.connect.DohJson
import dev.framecraft.app.connect.DohProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DohFailoverTest {
    private val a = DohProvider("a", "A", "https://a.example/dns-query")
    private val b = DohProvider("b", "B", "https://b.example/dns-query")
    private val c = DohProvider("c", "C", "https://c.example/dns-query")

    @Test
    fun parsesAnswersAndSkipsOtherTypes() {
        val json = """
            {"Status":0,"Answer":[
              {"name":"example.ru","type":1,"TTL":60,"data":"93.184.216.34"},
              {"name":"example.ru","type":5,"TTL":60,"data":"alias.example.ru"},
              {"name":"example.ru","type":28,"TTL":60,"data":"2606:2800::1"}
            ]}
        """.trimIndent()
        assertEquals(listOf("93.184.216.34", "2606:2800::1"), DohJson.parse(json))
        assertEquals(emptyList<String>(), DohJson.parse("not json"))
    }

    @Test
    fun firstProviderWins() {
        val doh = DohFailover(listOf(a, b)) { _, _ -> listOf("1.1.1.1") }
        val ans = doh.resolve("example.ru").getOrThrow()
        assertEquals("1.1.1.1", ans.address)
        assertEquals("a", ans.provider)
    }

    @Test
    fun failoverToNextProvider() {
        val calls = mutableListOf<String>()
        val doh = DohFailover(listOf(a, b, c)) { p, _ ->
            calls += p.id
            if (p.id == "a") throw IOException("down")
            listOf("8.8.8.8")
        }
        val ans = doh.resolve("example.ru").getOrThrow()
        assertEquals("b", ans.provider)
        assertEquals(listOf("a", "b"), calls)
    }

    @Test
    fun breakerSkipsFailingProviderAfterThreshold() {
        var now = 0L
        val breaker = CircuitBreaker(failures = 2, cooldownMs = 1000, clock = { now })
        val doh = DohFailover(listOf(a, b), breaker) { p, _ ->
            if (p.id == "a") throw IOException("down")
            listOf("9.9.9.9")
        }
        doh.resolve("one.ru")
        doh.resolve("two.ru")
        assertFalse(breaker.available("a"))
        val calls = mutableListOf<String>()
        val doh2 = DohFailover(listOf(a, b), breaker) { p, _ -> calls += p.id; listOf("9.9.9.9") }
        assertEquals("b", doh2.resolve("three.ru").getOrThrow().provider)
        assertEquals(listOf("b"), calls)
        now = 1001
        assertTrue(breaker.available("a"))
    }

    @Test
    fun allFailuresReturnError() {
        val doh = DohFailover(listOf(a, b)) { _, _ -> throw IOException("down") }
        assertTrue(doh.resolve("example.ru").isFailure)
        assertTrue(doh.resolveAll("example.ru").isFailure)
    }

    @Test
    fun emptyHostRejected() {
        val doh = DohFailover(listOf(a)) { _, _ -> listOf("1.1.1.1") }
        assertTrue(doh.resolve("  ").isFailure)
    }

    @Test
    fun emptyAnswerCountsAsFailure() {
        val doh = DohFailover(listOf(a, b)) { p, _ -> if (p.id == "a") emptyList() else listOf("2.2.2.2") }
        assertEquals("b", doh.resolve("example.ru").getOrThrow().provider)
    }

    @Test
    fun resolveAllReturnsEveryAddress() {
        val doh = DohFailover(listOf(a)) { _, _ -> listOf("1.1.1.1", "2.2.2.2") }
        val all = doh.resolveAll("example.ru").getOrThrow()
        assertEquals(listOf("1.1.1.1", "2.2.2.2"), all.map { it.address })
        assertEquals("a", all.first().provider)
    }

    @Test
    fun healthyReflectsBreakerState() {
        var now = 0L
        val breaker = CircuitBreaker(failures = 1, cooldownMs = 500, clock = { now })
        val doh = DohFailover(listOf(a, b), breaker) { p, _ ->
            if (p.id == "a") throw IOException("down")
            listOf("1.1.1.1")
        }
        doh.resolve("example.ru")
        assertEquals(listOf("b"), doh.healthy())
        now = 600
        assertEquals(listOf("a", "b"), doh.healthy())
    }
}
