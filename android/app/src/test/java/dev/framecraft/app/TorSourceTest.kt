package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.tor.TorBridges
import dev.framecraft.app.tor.TorPlanner
import dev.framecraft.app.tor.TorTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorSourceTest {
    @Test
    fun webtunnelListFiltering() {
        val text = """
            # comment
            obfs4 1.2.3.4:443 cert=x
            webtunnel [2001:db8::1]:443 FP url=https://a.example/
            webtunnel 5.6.7.8:443 FP url=https://b.example/
        """.trimIndent()
        val lines = TorBridges.webtunnelLines(text)
        assertEquals(2, lines.size)
        assertEquals(true, lines.all { it.startsWith("webtunnel ") })
    }

    @Test
    fun iatJunkRewritesOnlyObfs4() {
        val lines = listOf(
            "obfs4 1.2.3.4:443 FP cert=abc iat-mode=0",
            "obfs4 5.6.7.8:443 FP cert=def",
            "webtunnel [2001:db8::1]:443 FP url=https://a.example/",
        )
        val out = TorBridges.applyIat(lines, 2)
        assertEquals("obfs4 1.2.3.4:443 FP cert=abc iat-mode=2", out[0])
        assertEquals("obfs4 5.6.7.8:443 FP cert=def iat-mode=2", out[1])
        assertEquals(lines[2], out[2])
    }

    @Test
    fun organizeOrdersKindsAndCapsPerKind() {
        val lines = listOf(
            "meek_lite 192.0.2.1:80 url=https://m/",
            "snowflake 192.0.2.2:80 url=https://s/",
            "obfs4 5.6.7.8:443 cert=x",
            "webtunnel 1.2.3.4:443 a url=https://a/",
            "webtunnel 1.2.3.5:443 b url=https://b/",
            "webtunnel 1.2.3.6:443 c url=https://c/",
            "webtunnel 1.2.3.7:443 d url=https://d/",
            "webtunnel 1.2.3.8:443 e url=https://e/",
            "webtunnel 1.2.3.4:443 a url=https://a/",
        )
        val out = TorBridges.organize(lines)
        assertEquals(7, out.size)
        assertTrue(out.take(4).all { it.startsWith("webtunnel ") })
        assertTrue(out[4].startsWith("snowflake "))
        assertTrue(out[5].startsWith("obfs4 "))
        assertTrue(out[6].startsWith("meek_lite "))
        assertEquals(out.distinct(), out)
    }

    @Test
    fun sourceLabelsCombineAutomaticSources() {
        assertEquals("Moat + РЕПО + сайт", TorBridges.sourceLabel("moat+repo+page"))
        assertEquals("браузер", TorBridges.sourceLabel("webview"))
        assertEquals("авто", TorBridges.sourceLabel(""))
        assertEquals(2, TorBridges.REPO_URLS.size)
    }

    @Test
    fun autoPlannerKeepsAutoLabelAcrossFetchedKinds() {
        val cfg = AppConfig(
            autoBridges = AutoBridgeCache(
                bridges = listOf(
                    "obfs4 5.6.7.8:443 cert=x",
                    "webtunnel 1.2.3.4:443 a url=https://a/",
                    "snowflake 192.0.2.2:80 url=https://s/",
                ),
            ),
        )
        val specs = TorPlanner.autoSpecs(cfg)
        assertEquals(listOf("webtunnel", "snowflake", "obfs4"), specs.map { it.pluginKey })
        assertTrue(specs.all { it.mode == TorTransport.AUTO && it.label == "Авто" })
        assertTrue(TorPlanner.autoSpecs(AppConfig()).isEmpty())
    }
}
