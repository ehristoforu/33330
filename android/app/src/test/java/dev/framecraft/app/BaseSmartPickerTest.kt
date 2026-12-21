package dev.framecraft.app

import dev.framecraft.app.base.BaseProbeResult
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseSmartPickerTest {
    private fun strategy(id: String, tags: List<String>, weight: Int = 0, enabled: Boolean = true) =
        BaseStrategy(
            id = id,
            name = id,
            tags = tags,
            protocol = "tls",
            weight = weight,
            enabled = enabled,
            args = listOf("-s1+h"),
        )

    @Test
    fun phasesCoverThreeStages() {
        assertEquals(3, BaseSmartPicker.phases.size)
        assertEquals("PQ-TLS/YouTube", BaseSmartPicker.phases[0].name)
        assertTrue(BaseSmartPicker.phases[0].requiresPq)
        assertEquals("TCP/Google", BaseSmartPicker.phases[1].name)
        assertEquals("QUIC/Discord", BaseSmartPicker.phases[2].name)
    }

    @Test
    fun candidatesFilterByTagsAndWeight() {
        val all = listOf(
            strategy("low", listOf("tls"), weight = 1),
            strategy("high", listOf("youtube"), weight = 9),
            strategy("off", listOf("tls"), weight = 10, enabled = false),
            strategy("unrelated", listOf("other"), weight = 20),
        )
        val picked = BaseSmartPicker.candidatesFor(all, BaseSmartPicker.phases[0], limit = 8)
        assertEquals(listOf("high", "low"), picked.map { it.id })
    }

    @Test
    fun candidatesPreferOperatorAndNetworkAffinity() {
        val generic = strategy("generic", listOf("tls", "universal"), weight = 100)
        val mts = strategy("mts", listOf("tls", "mts", "operator", "mobile", "mss"), weight = 50)
        val rostelecom = strategy("rt", listOf("tls", "rostelecom", "operator", "wifi", "clean", "no-oob"), weight = 40)
        val picked = BaseSmartPicker.candidatesFor(
            listOf(generic, mts, rostelecom),
            BaseSmartPicker.phases[0],
            operatorKey = "mts",
            wifi = false,
        )
        assertEquals("mts", picked.first().id)
        val wifiPicked = BaseSmartPicker.candidatesFor(
            listOf(generic, mts, rostelecom),
            BaseSmartPicker.phases[0],
            operatorKey = "rostelecom",
            wifi = true,
        )
        assertEquals("rt", wifiPicked.first().id)
        val genericPicked = BaseSmartPicker.candidatesFor(
            listOf(generic, mts, rostelecom),
            BaseSmartPicker.phases[0],
        )
        assertEquals("generic", genericPicked.first().id)
    }

    @Test
    fun candidatesRespectLimit() {
        val all = (1..12).map { strategy("s$it", listOf("tls"), weight = it) }
        val picked = BaseSmartPicker.candidatesFor(all, BaseSmartPicker.phases[0], limit = 5)
        assertEquals(5, picked.size)
        assertEquals("s12", picked.first().id)
    }

    @Test
    fun protocolAnyMatchesEveryPhase() {
        val any = BaseStrategy(id = "any", name = "any", args = listOf("-s"), protocol = "any")
        BaseSmartPicker.phases.forEach { phase ->
            assertTrue(BaseSmartPicker.candidatesFor(listOf(any), phase).isNotEmpty())
        }
    }

    @Test
    fun rankPrefersFastestSuccessfulProbe() {
        val results = listOf(
            BaseProbeResult("slow", 0, true, 900),
            BaseProbeResult("fast", 0, true, 120),
            BaseProbeResult("failed", 0, false, 1),
        )
        assertEquals("fast", BaseSmartPicker.rank(results))
    }

    @Test
    fun rankPenalizesLaterPhases() {
        assertEquals(
            "first",
            BaseSmartPicker.rank(
                listOf(
                    BaseProbeResult("first", 0, true, 100),
                    BaseProbeResult("second", 2, true, 95),
                ),
            ),
        )
    }

    @Test
    fun rankReturnsNullWhenNothingWorked() {
        assertNull(BaseSmartPicker.rank(listOf(BaseProbeResult("a", 0, false, 0))))
        assertNull(BaseSmartPicker.rank(emptyList()))
    }

    @Test
    fun scoreIsBoundedForSlowProbes() {
        val fast = BaseSmartPicker.score(BaseProbeResult("a", 0, true, 50))
        val slow = BaseSmartPicker.score(BaseProbeResult("b", 0, true, 60_000))
        assertTrue(fast > slow)
        assertTrue(slow > Long.MIN_VALUE)
    }

    @Test
    fun storedIdFallsBackToSharedStrategy() {
        val base = AppSettings(baseStrategy = "shared")
        assertEquals("shared", BaseSmartPicker.storedId(base, wifi = true))
        assertEquals("shared", BaseSmartPicker.storedId(base, wifi = false))
    }

    @Test
    fun storedIdPrefersNetworkSpecific() {
        val s = AppSettings(
            baseStrategy = "shared",
            baseStrategyWifi = "wifi-1",
            baseStrategyMobile = "mobile-1",
        )
        assertEquals("wifi-1", BaseSmartPicker.storedId(s, wifi = true))
        assertEquals("mobile-1", BaseSmartPicker.storedId(s, wifi = false))
    }

    @Test
    fun withStrategyWritesOnlyMatchingNetwork() {
        val s = AppSettings(baseStrategy = "shared")
        val wifi = BaseSmartPicker.withStrategy(s, wifi = true, id = "w1")
        assertEquals("w1", wifi.baseStrategyWifi)
        assertEquals("", wifi.baseStrategyMobile)
        assertEquals("shared", wifi.baseStrategy)
        val mobile = BaseSmartPicker.withStrategy(wifi, wifi = false, id = "m1")
        assertEquals("w1", mobile.baseStrategyWifi)
        assertEquals("m1", mobile.baseStrategyMobile)
    }

    @Test
    fun networkLabelIsStable() {
        assertEquals("Wi-Fi", BaseSmartPicker.networkLabel(true))
        assertEquals("Мобильная", BaseSmartPicker.networkLabel(false))
    }

    @Test
    fun pqProbeOutranksPlainProbe() {
        val plain = BaseProbeResult("plain", 0, true, 500, downloadedBytes = 30_000, pqOk = false)
        val pq = BaseProbeResult("pq", 0, true, 600, downloadedBytes = 30_000, pqOk = true)
        assertTrue(BaseSmartPicker.score(pq) > BaseSmartPicker.score(plain))
        assertEquals("pq", BaseSmartPicker.rank(listOf(plain, pq)))
    }

    @Test
    fun largerDownloadOutranksSmaller() {
        val small = BaseProbeResult("small", 0, true, 200, downloadedBytes = 24_576)
        val large = BaseProbeResult("large", 0, true, 200, downloadedBytes = 96_000)
        assertTrue(BaseSmartPicker.score(large) > BaseSmartPicker.score(small))
    }

    @Test
    fun classifiesTwoAttemptVerdicts() {
        assertEquals("cancelled", BaseSmartPicker.classify(0, 1))
        assertEquals("fail", BaseSmartPicker.classify(0, 2))
        assertEquals("unstable", BaseSmartPicker.classify(1, 2))
        assertEquals("pass", BaseSmartPicker.classify(2, 2))
    }

    @Test
    fun unstableProbeRanksBelowStableProbe() {
        val stable = BaseProbeResult("stable", 0, true, 500, downloadedBytes = 30_000, pqOk = true, attempts = 2, successes = 2)
        val unstable = BaseProbeResult("unstable", 0, true, 100, downloadedBytes = 30_000, pqOk = true, attempts = 2, successes = 1)
        assertEquals("pass", stable.verdict)
        assertEquals("unstable", unstable.verdict)
        assertTrue(BaseSmartPicker.score(stable) > BaseSmartPicker.score(unstable))
        assertEquals("stable", BaseSmartPicker.rank(listOf(unstable, stable)))
    }
}
