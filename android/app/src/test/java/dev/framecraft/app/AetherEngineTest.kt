package dev.framecraft.app

import dev.framecraft.app.connect.AetherEngine
import dev.framecraft.app.connect.BaseExitPolicy
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AetherEngineTest {
    @Test
    fun defaultArgsUseGoolWithNat64() {
        val args = AetherEngine.buildArgs(AppSettings(), 1819, File("/tmp/aether"))
        assertTrue(args.containsAll(listOf("--bind", "127.0.0.1:1819", "--protocol", "gool", "--nat64", "auto")))
        assertFalse(args.contains("--exit-loc-secs"))
    }

    @Test
    fun countryPolicyBecomesExitLocArgument() {
        val allow = AppSettings(baseExitCountries = "de,US", baseExitCheckSeconds = 30)
        val allowArgs = AetherEngine.buildArgs(allow, 1819, File("/tmp/aether"))
        val allowAt = allowArgs.indexOf("--exit-loc")
        assertTrue(allowAt >= 0)
        assertEquals("DE,US", allowArgs[allowAt + 1])
        assertEquals("30", allowArgs[allowArgs.indexOf("--exit-loc-secs") + 1])

        val deny = AppSettings(baseExitCountries = "IR,RU", baseExitCountriesExclude = true)
        val denyArgs = AetherEngine.buildArgs(deny, 1819, File("/tmp/aether"))
        assertEquals("!IR,RU", denyArgs[denyArgs.indexOf("--exit-loc") + 1])
    }

    @Test
    fun masqueAndHttp2FlagsAreMapped() {
        val args = AetherEngine.buildArgs(
            AppSettings(aetherProtocol = "masque", masqueTransport = "http2"),
            1819,
            File("/tmp/aether"),
        )
        assertTrue(args.contains("--h2"))
        assertFalse(args.contains("--nat64"))
    }

    @Test
    fun aetherModeNormalization() {
        assertEquals(BaseModeCatalog.AETHER, BaseModeCatalog.normalize("aether"))
        assertEquals("gool", BaseModeCatalog.normalizeAetherProtocol("gool"))
        assertEquals("US", BaseModeCatalog.normalizeAetherNat64("us"))
        assertEquals("auto", BaseModeCatalog.normalizeAetherNat64("bad"))
        assertEquals("!DE,US", BaseExitPolicy.spec("us,de", exclude = true))
    }
}
