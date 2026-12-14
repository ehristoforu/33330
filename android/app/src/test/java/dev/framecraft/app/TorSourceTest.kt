package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.tor.TorBridges
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
    fun sourceSettingRoundTrip() {
        val cfg = AppConfig(settings = dev.framecraft.app.data.AppSettings(torAutoSource = TorBridges.SRC_REPO))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals(TorBridges.SRC_REPO, back.settings.torAutoSource)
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
    fun autoSourceIdsAreStable() {
        assertEquals(listOf("moat", "repo"), TorBridges.AUTO_SOURCES.map { it.first })
        assertEquals("repo", TorBridges.normalizeSource("igareck"))
        assertEquals("repo", TorBridges.normalizeSource("scriptzteam"))
        assertEquals("moat", TorBridges.normalizeSource("unknown"))
        assertEquals(2, TorBridges.REPO_URLS.size)
    }
}
