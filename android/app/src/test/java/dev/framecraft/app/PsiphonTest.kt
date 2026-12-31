package dev.framecraft.app

import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.PsiphonCatalog
import dev.framecraft.app.connect.PsiphonConfig
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PsiphonTest {
    @Test
    fun catalogNormalizesModeRegionAndDns() {
        assertEquals(BaseModeCatalog.PSIPHON, BaseModeCatalog.normalize(" PsiphonVPN "))
        assertEquals("Psiphon", BaseModeCatalog.label("psiphon"))
        assertEquals(PsiphonCatalog.CDN, PsiphonCatalog.normalizeMode("CDN"))
        assertEquals(PsiphonCatalog.AUTO, PsiphonCatalog.normalizeMode("other"))
        assertEquals("RU", PsiphonCatalog.normalizeRegion(" ru "))
        assertEquals(PsiphonCatalog.REGION_AUTO, PsiphonCatalog.normalizeRegion("invalid-region"))
        assertEquals(PsiphonCatalog.REGION_AUTO, PsiphonCatalog.normalizeRegion(""))
        assertEquals(PsiphonCatalog.DNS_RUSSIA, PsiphonCatalog.normalizeDnsPreset("unknown"))
        assertEquals("auto", PsiphonCatalog.normalizeDeviceRegion(""))
        assertEquals("RU", PsiphonCatalog.normalizeDeviceRegion("bad-region"))
        assertEquals("RU", PsiphonCatalog.normalizeDeviceRegion(" ru "))
        assertEquals(PsiphonCatalog.russiaDns, PsiphonCatalog.dnsServersFor(AppSettings()))
        assertEquals(PsiphonCatalog.publicDns, PsiphonCatalog.dnsServersFor(AppSettings(psiphonDnsPreset = "public")))
        assertTrue(PsiphonCatalog.dnsServersFor(AppSettings(psiphonDnsPreset = "off")).isEmpty())
        assertEquals(
            listOf("1.1.1.1:53", "9.9.9.9:9953"),
            PsiphonCatalog.dnsServersFor(AppSettings(psiphonDnsPreset = "custom", psiphonDnsCustom = "1.1.1.1:53, 1.2.3.4:70000, 9.9.9.9:9953")),
        )
    }

    @Test
    fun ladderCoversAutoCdnDirectAndInproxy() {
        val auto = PsiphonConfig.rungs(AppSettings())
        assertEquals(listOf("A", "D", "C"), auto.map { it.name })
        assertEquals(listOf("A", "D"), PsiphonConfig.rungs(AppSettings(psiphonInproxy = false)).map { it.name })
        assertEquals(listOf("A", "D"), PsiphonConfig.rungs(AppSettings(psiphonUpstreamProxy = "127.0.0.1:9050")).map { it.name })
        assertEquals(listOf("CDN"), PsiphonConfig.rungs(AppSettings(psiphonMode = "cdn")).map { it.name })
        assertEquals(listOf("D"), PsiphonConfig.rungs(AppSettings(psiphonMode = "direct")).map { it.name })
        assertEquals(listOf("C"), PsiphonConfig.rungs(AppSettings(psiphonMode = "inproxy")).map { it.name })
        assertEquals(listOf("A", "D"), PsiphonConfig.rungs(AppSettings(psiphonViaWarp = true)).map { it.name })
        assertTrue(PsiphonConfig.rungs(AppSettings(psiphonViaWarp = true, psiphonMode = "inproxy")).isEmpty())
        assertFalse(auto.first().cdn)
        assertTrue(auto[0].disableTactics)
        assertTrue(auto[2].inproxy)
    }

    @Test
    fun directAndInproxyRungsMatchDefaultWorkerPool() {
        val rungs = PsiphonConfig.rungs(AppSettings())
        assertEquals(12, rungs[0].workerPool)
        assertEquals(16, rungs[1].workerPool)
        assertEquals(16, rungs[2].workerPool)
    }

    @Test
    fun buildAppliesRussiaDefaultsAndRegionPin() {
        val settings = AppSettings()
        val auto = PsiphonConfig.build(settings, 1080, "/data/psiphon", PsiphonConfig.rungs(settings).first())
        assertEquals(1080, auto.getInt("LocalSocksProxyPort"))
        assertEquals("RU", auto.getString("DeviceRegion"))
        assertEquals("", auto.getString("EgressRegion"))
        assertEquals(60, auto.getInt("EstablishTunnelTimeoutSeconds"))
        assertEquals(1.0, auto.getDouble("DNSResolverPreferAlternateServerProbability"), 0.0)
        assertEquals(2, auto.getInt("DNSResolverAttemptsPerPreferredServer"))
        assertEquals(PsiphonCatalog.russiaDns.size, auto.getJSONArray("DNSResolverPreferredAlternateServers").length())
        assertTrue(auto.getBoolean("DisableTactics"))
        assertEquals(12, auto.getInt("ConnectionWorkerPoolSize"))
        assertTrue(auto.has("LimitTunnelProtocols"))
        assertTrue(auto.has("InitialLimitTunnelProtocols"))

        val pinned = PsiphonConfig.build(settings, 1081, "/data/psiphon", PsiphonConfig.rungs(settings).first(), "DE")
        assertEquals("DE", pinned.getString("EgressRegion"))
        assertEquals(PsiphonConfig.REGION_PHASE_TIMEOUT_SECONDS, pinned.getInt("EstablishTunnelTimeoutSeconds"))
        assertFalse(pinned.has("InitialLimitTunnelProtocols"))
        assertFalse(pinned.has("LimitTunnelProtocols"))

        val chainSettings = AppSettings(psiphonViaWarp = true, psiphonUpstreamProxy = "127.0.0.1:1830")
        val chainRung = PsiphonConfig.rungs(chainSettings).first()
        val chained = PsiphonConfig.build(chainSettings, 1083, "/data/psiphon", chainRung)
        assertEquals("socks5://127.0.0.1:1830", chained.getString("UpstreamProxyURL"))
        assertEquals(
            listOf("FRONTED-MEEK-OSSH", "FRONTED-MEEK-HTTP-OSSH"),
            chained.getJSONArray("LimitTunnelProtocols").let { a -> List(a.length()) { i -> a.getString(i) } },
        )
        val chainedPinned = PsiphonConfig.build(chainSettings, 1084, "/data/psiphon", chainRung, "DE")
        assertEquals("DE", chainedPinned.getString("EgressRegion"))
        assertFalse(chainedPinned.has("InitialLimitTunnelProtocols"))
        assertEquals(
            PsiphonCatalog.chainableProtocols,
            chainedPinned.getJSONArray("LimitTunnelProtocols").let { a -> List(a.length()) { i -> a.getString(i) } },
        )
        val directChain = AppSettings(psiphonViaWarp = true, psiphonMode = "direct", psiphonUpstreamProxy = "127.0.0.1:1831")
        val directCfg = PsiphonConfig.build(directChain, 1085, "/data/psiphon", PsiphonConfig.rungs(directChain).single())
        assertEquals(
            PsiphonCatalog.chainableProtocols,
            directCfg.getJSONArray("LimitTunnelProtocols").let { a -> List(a.length()) { i -> a.getString(i) } },
        )
    }

    @Test
    fun buildRespectsCustomDnsProxyAndCdn() {
        val settings = AppSettings(
            psiphonMode = "cdn",
            psiphonDeviceRegion = "auto",
            psiphonDnsPreset = "off",
            psiphonCdnEdges = "1.2.3.4\n5.6.7.0/24",
            psiphonCdnSni = "cdn.example.com",
            psiphonWorkerPool = 64,
            psiphonUpstreamProxy = "127.0.0.1:1080",
        )
        val rung = PsiphonConfig.rungs(settings).single()
        val config = PsiphonConfig.build(settings, 1082, "/data/psiphon", rung)
        assertEquals("socks5://127.0.0.1:1080", config.getString("UpstreamProxyURL"))
        assertFalse(config.has("DeviceRegion"))
        assertFalse(config.has("DNSResolverPreferredAlternateServers"))
        assertEquals(32, config.getInt("ConnectionWorkerPoolSize"))
        assertTrue(config.has("FrontedMeekDialOverrides"))
        assertEquals(1.0, config.getDouble("FrontedMeekDialOverridesProbability"), 0.0)
        assertTrue(config.getBoolean("FrontedMeekCDNScanUseBuiltInSpec"))
        val spec = config.getJSONObject("FrontedMeekCDNScanSpec")
        assertEquals(2, spec.getJSONArray("IPCandidates").length())
        assertEquals("cdn.example.com", spec.getJSONArray("SNIServerNames").getString(0))
        val pref = config.getJSONArray("InitialLimitTunnelProtocols")
        assertTrue(pref.length() > 0)
        assertTrue(PsiphonCatalog.chainableProtocols.contains(pref.getString(0)))
    }

    @Test
    fun parseCdnInputsValidatesValues() {
        assertEquals(listOf("23.215.0.206", "104.16.0.0/12"), PsiphonCatalog.parseCdnIps("23.215.0.206, 104.16.0.0/12, bad"))
        assertEquals(listOf("cdn.example.com"), PsiphonCatalog.parseCdnSni("cdn.example.com, bad_host"))
        assertFalse(PsiphonCatalog.validServer("1.1.1.1:99999"))
        assertTrue(PsiphonCatalog.validServer("9.9.9.9:9953"))
        assertTrue(PsiphonCatalog.isIpv4Cidr("10.0.0.0/8"))
        assertFalse(PsiphonCatalog.isIpv4Cidr("10.0.0.0/33"))
    }

    @Test
    fun configRoundTripsNewSettings() {
        val cfg = AppConfig(
            settings = AppSettings(
                baseMode = "psiphon",
                psiphonMode = "cdn",
                psiphonRegion = "DE",
                psiphonDeviceRegion = "auto",
                psiphonDnsPreset = "custom",
                psiphonDnsCustom = "9.9.9.9:9953",
                psiphonCdnEdges = "1.2.3.4",
                psiphonCdnSni = "example.com",
                psiphonWorkerPool = 20,
                psiphonDisableTactics = false,
                psiphonInproxy = false,
                psiphonUpstreamProxy = "127.0.0.1:1080",
                psiphonViaWarp = true,
            ),
        )
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString())).settings
        assertEquals("psiphon", back.baseMode)
        assertEquals("cdn", back.psiphonMode)
        assertEquals("DE", back.psiphonRegion)
        assertEquals("auto", back.psiphonDeviceRegion)
        assertEquals("custom", back.psiphonDnsPreset)
        assertEquals("9.9.9.9:9953", back.psiphonDnsCustom)
        assertEquals("1.2.3.4", back.psiphonCdnEdges)
        assertEquals("example.com", back.psiphonCdnSni)
        assertEquals(20, back.psiphonWorkerPool)
        assertFalse(back.psiphonDisableTactics)
        assertFalse(back.psiphonInproxy)
        assertEquals("127.0.0.1:1080", back.psiphonUpstreamProxy)
        assertTrue(back.psiphonViaWarp)
        val clamped = AppConfig.fromJson(JSONObject().put("settings", JSONObject().put("psiphonWorkerPool", 99).put("baseMode", "psiphon_vpn"))).settings
        assertEquals(32, clamped.psiphonWorkerPool)
        assertEquals("psiphon", clamped.baseMode)
    }
}
