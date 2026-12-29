package dev.framecraft.app

import dev.framecraft.app.connect.AwgJunk
import dev.framecraft.app.connect.AwgParams
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.VpnConfigParser
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ModeConfigTest {
    private val key = Base64.getEncoder().encodeToString(ByteArray(32) { 3 })
    private val peer = Base64.getEncoder().encodeToString(ByteArray(32) { 5 })
    private val psk = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })

    @Test
    fun catalogResolvesModesAndPresets() {
        assertEquals(BaseModeCatalog.BASE, BaseModeCatalog.normalize("unknown"))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize(" WARP "))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize("awg"))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize("autowarp"))
        assertEquals("Гибрид", BaseModeCatalog.label("hybrid"))
        assertEquals("162.159.192.1:500", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "engage")))
        assertEquals("1.2.3.4:2408", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "custom", customWarpEndpoint = " 1.2.3.4:2408 ")))
        assertEquals("", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "auto")))
        assertEquals(AwgJunk(8, 24, 88), BaseModeCatalog.junkFor("aggressive"))
        assertEquals("", BaseModeCatalog.i1For("off"))
        assertTrue(BaseModeCatalog.i1For("compact").isNotEmpty())
        assertEquals("", BaseModeCatalog.i1For("auto"))
        assertEquals("https://dns.google/dns-query", BaseModeCatalog.dnsUrlFor("google"))
        assertEquals(listOf("8.8.8.8", "8.8.4.4"), BaseModeCatalog.dnsServersFor("google"))
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), BaseModeCatalog.dnsServersFor("auto"))
        assertEquals("https://d.webshiftvpn.ru/dns-query", BaseModeCatalog.dnsUrlFor("webshift"))
        assertEquals(listOf("31.31.207.68"), BaseModeCatalog.dnsServersFor("webshift"))
        assertEquals("https://dns.dns-ai.ru/dns-query", DnsCatalog.dohFor("dnsai"))
        assertEquals("https://dns.wlrus.cfd/dns-query", DnsCatalog.dohFor("wlrus"))
        assertEquals("auto", DnsCatalog.normalize("unknown"))
    }

    @Test
    fun parserReadsAwgConfAndReserved() {
        val conf = """
            [Interface]
            PrivateKey = $key
            Address = 172.16.0.2/32, 2606:4700::2/128
            DNS = 1.1.1.1, 1.0.0.1
            MTU = 1280
            Jc = 4
            Jmin = 40
            Jmax = 70
            S1 = 20
            S2 = 12
            S3 = 7
            S4 = 9
            H1 = 101
            H2 = 202
            H3 = 303
            H4 = 404
            I1 = <b 0x01>

            [Peer]
            PublicKey = $peer
            PresharedKey = $psk
            Endpoint = engage.cloudflareclient.com:2408
            Reserved = 108, 125, 1
        """.trimIndent()
        val parsed = VpnConfigParser.parse(conf, "my-awg.conf").getOrThrow()
        assertEquals("my-awg", parsed.label)
        assertEquals(key, parsed.privateKey)
        assertEquals(peer, parsed.peerPublicKey)
        assertEquals(psk, parsed.presharedKey)
        assertEquals("172.16.0.2", parsed.addressV4)
        assertEquals("2606:4700::2", parsed.addressV6)
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), parsed.dns)
        assertEquals(listOf(108, 125, 1), parsed.reserved)
        assertTrue(parsed.isWarp)
        assertEquals(4, parsed.awg.jc)
        assertEquals(40, parsed.awg.jmin)
        assertEquals(70, parsed.awg.jmax)
        assertEquals(20, parsed.awg.s1)
        assertEquals(12, parsed.awg.s2)
        assertEquals(7, parsed.awg.s3)
        assertEquals(9, parsed.awg.s4)
        assertEquals(101L, parsed.awg.h1)
        assertEquals(404L, parsed.awg.h4)
        assertEquals("<b 0x01>", parsed.awg.i1)
        val ini = VpnConfigParser.toIni(parsed)
        assertTrue(ini.contains("S3 = 7"))
        assertTrue(ini.contains("Reserved = 108, 125, 1"))
        assertTrue(VpnConfigParser.parse("", "x").isFailure)
        assertTrue(VpnConfigParser.parse("[Interface]\nPrivateKey = bad\n[Peer]\nPublicKey = $peer\nEndpoint = 1.2.3.4:2408", "x").isFailure)
        val clientIdConf = conf.replace("Reserved = 108, 125, 1", "ClientId = bH0B")
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parse(clientIdConf, "cid.conf").getOrThrow().reserved)
        val ranged = conf.replace("Jmax = 70", "Jmax = 2000").replace("H1 = 101", "H1 = 101-202")
        val rangedParsed = VpnConfigParser.parse(ranged).getOrThrow()
        assertEquals(1024, rangedParsed.awg.jmax)
        assertEquals(101L, rangedParsed.awg.h1)
    }

    @Test
    fun parserAcceptsReservedFormats() {
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("108, 125, 1"))
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("bH0B"))
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("6c7d01"))
        assertEquals(listOf(0, 0, 0), VpnConfigParser.parseReserved(""))
        assertEquals(listOf(0, 0, 0), VpnConfigParser.parseReserved("300,1,2"))
    }

    @Test
    fun identityAndProfileRoundTrip() {
        val identity = WarpIdentity(
            privateKey = key,
            publicKey = peer,
            peerPublicKey = peer,
            clientId = "bH0B",
            reserved = listOf(108, 125, 1),
            addressV4 = "172.16.0.2",
            addressV6 = "2606:4700::2",
        )
        assertTrue(identity.isValid())
        val restored = WarpIdentity.fromJson(identity.toJson().toString())
        assertEquals(identity, restored)
        val raw = identity.toJson().put("addressV4", "172.16.0.2/32").put("addressV6", "2606:4700::2/128")
        val stripped = WarpIdentity.fromJson(raw.toString())
        assertEquals("172.16.0.2", stripped?.addressV4)
        assertEquals("2606:4700::2", stripped?.addressV6)
        assertNull(WarpIdentity.fromJson(JSONObject().put("ok", false).toString()))

        val profile = ParsedVpnConfig(
            label = "awg",
            privateKey = key,
            peerPublicKey = peer,
            endpoint = "1.2.3.4:51820",
            dns = listOf("9.9.9.9"),
            reserved = listOf(1, 2, 3),
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, s1 = 1, s2 = 2, s3 = 3, s4 = 4, h1 = 5, h2 = 6, h3 = 7, h4 = 8, i1 = "<r 4>"),
        )
        val back = ParsedVpnConfig.fromJson(profile.toJson().toString())
        assertEquals(profile, back)
    }

    @Test
    fun directBuilderCoversWarpAwgAndCustom() {
        val identity = WarpIdentity(
            privateKey = key,
            publicKey = peer,
            peerPublicKey = peer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
            addressV6 = "2606:4700::2",
        )
        val warp = DirectModeConfigBuilder.build(identity, null, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertTrue(BaseModeCatalog.verifiedEndpoints.contains(warp.getString("endpoint")))
        assertEquals(key, warp.getString("privateKey"))
        assertEquals("172.16.0.2", warp.getString("addressV4"))
        assertEquals("2606:4700::2", warp.getString("addressV6"))
        assertEquals(3, warp.getJSONArray("reserved").length())
        val warpAwg = warp.getJSONObject("awg")
        assertEquals(3, warpAwg.getInt("jc"))
        assertEquals(0, warpAwg.getInt("s1"))
        assertEquals("", warpAwg.getString("i1"))
        assertTrue(warp.getBoolean("awgStealth"))
        assertEquals("compact", warp.getString("i1Preset"))
        assertTrue(warp.getJSONArray("endpoints").length() > 1)

        val v4Only = DirectModeConfigBuilder.build(identity, null, AppSettings(warpIpv4Only = true), BaseModeCatalog.AUTOWARP)
        assertEquals("", v4Only.getString("addressV6"))

        val awgSettings = AppSettings(awgJunkPreset = "aggressive", awgI1Preset = "compact")
        val awg = DirectModeConfigBuilder.build(identity, null, awgSettings, BaseModeCatalog.AUTOWARP)
        val awgJson = awg.getJSONObject("awg")
        assertEquals(8, awgJson.getInt("jc"))
        assertEquals(24, awgJson.getInt("jmin"))
        assertEquals(88, awgJson.getInt("jmax"))
        assertEquals(0, awgJson.getInt("s1"))
        assertEquals(0, awgJson.getInt("s2"))
        assertEquals("", awgJson.getString("i1"))
        assertEquals("", awgJson.getString("i2"))
        assertTrue(awg.getBoolean("awgStealth"))
        assertEquals("compact", awg.getString("i1Preset"))

        val offCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "off", awgJunkPreset = "off"), BaseModeCatalog.AUTOWARP)
        val off = offCfg.getJSONObject("awg")
        assertEquals(0, off.getInt("jc"))
        assertEquals("", off.getString("i1"))
        assertEquals("off", offCfg.getString("i1Preset"))

        val dualCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "dual-dns"), BaseModeCatalog.AUTOWARP)
        assertEquals("dual-dns", dualCfg.getString("i1Preset"))
        val dualQuicCfg = DirectModeConfigBuilder.build(identity, null, AppSettings(awgI1Preset = "dual-quic"), BaseModeCatalog.AUTOWARP)
        assertEquals("dual-quic", dualQuicCfg.getString("i1Preset"))

        val custom = ParsedVpnConfig(
            label = "custom",
            privateKey = key,
            peerPublicKey = peer,
            endpoint = "198.51.100.10:51820",
            addressV4 = "10.0.0.2",
            addressV6 = "fd00::2",
            mtu = 1380,
            reserved = listOf(4, 5, 6),
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, s1 = 1, s2 = 2, s3 = 3, s4 = 4, h1 = 5, h2 = 6, h3 = 7, h4 = 8, i1 = "<r 4>"),
        )
        val customJson = DirectModeConfigBuilder.build(identity, custom, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertEquals("198.51.100.10:51820", customJson.getString("endpoint"))
        assertEquals("10.0.0.2", customJson.getString("addressV4"))
        assertEquals("fd00::2", customJson.getString("addressV6"))
        assertEquals(1380, customJson.getInt("mtu"))
        assertEquals(6, customJson.getJSONArray("reserved").getInt(2))
        val customAwg = customJson.getJSONObject("awg")
        assertFalse(customJson.optBoolean("awgStealth", false))
        assertEquals(3, customAwg.getInt("s3"))
        assertEquals(4, customAwg.getInt("s4"))
        assertEquals("<r 4>", customAwg.getString("i1"))
        assertEquals(8, customAwg.getInt("h4"))
        val warpCustom = custom.copy(isWarp = true, peerPublicKey = VpnConfigParser.CLOUDFLARE_WARP_PUBKEY, endpoint = "162.159.192.1:2408")
        val warpCustomJson = DirectModeConfigBuilder.build(identity, warpCustom, AppSettings(), BaseModeCatalog.AUTOWARP)
        assertEquals("162.159.192.1:2408", warpCustomJson.getString("endpoint"))
        assertTrue(warpCustomJson.getJSONArray("endpoints").length() > 1)
    }

    @Test
    fun directBuilderPrefersScannedWarpEndpoints() {
        val identity = WarpIdentity(
            privateKey = key,
            publicKey = peer,
            peerPublicKey = peer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
        )
        val scanned = listOf("188.114.96.10:2408", "162.159.192.10:500")
        val cfg = DirectModeConfigBuilder.build(identity, null, AppSettings(), BaseModeCatalog.AUTOWARP, scanned)
        assertEquals(scanned.first(), cfg.getString("endpoint"))
        val endpoints = cfg.getJSONArray("endpoints")
        val values = (0 until endpoints.length()).map { endpoints.getString(it) }
        assertTrue(values.containsAll(scanned))
        assertTrue(values.contains(BaseModeCatalog.verifiedEndpoints.first()))
        val fixed = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(warpEndpointPreset = "engage"),
            BaseModeCatalog.AUTOWARP,
            scanned,
        )
        assertEquals("162.159.192.1:500", fixed.getString("endpoint"))
        assertTrue(WarpEndpoints.valid("188.114.96.10:2408"))
        assertTrue(WarpEndpoints.valid("[2606:4700::1]:2408"))
        assertFalse(WarpEndpoints.valid("188.114.96.10"))
        assertFalse(WarpEndpoints.valid(":2408"))
        assertFalse(WarpEndpoints.valid("188.114.96.10:70000"))
    }

    @Test
    fun directBuilderAppliesScanProfile() {
        val identity = WarpIdentity(
            privateKey = key,
            publicKey = peer,
            peerPublicKey = peer,
            reserved = listOf(1, 2, 3),
            addressV4 = "172.16.0.2",
        )
        val profile = ModeSecrets.WarpScanProfile(
            profile = "quic",
            i1 = "<b 0x16030100ff>",
            jc = 5,
            jmin = 30,
            jmax = 90,
        )
        val cfg = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(awgJunkPreset = "off", awgI1Preset = "compact"),
            BaseModeCatalog.AUTOWARP,
            emptyList(),
            profile,
        )
        assertFalse(cfg.getBoolean("awgStealth"))
        assertEquals("off", cfg.getString("i1Preset"))
        val awg = cfg.getJSONObject("awg")
        assertEquals(5, awg.getInt("jc"))
        assertEquals(30, awg.getInt("jmin"))
        assertEquals(90, awg.getInt("jmax"))
        assertEquals("<b 0x16030100ff>", awg.getString("i1"))
        val invalid = profile.copy(i1 = "plain", jc = 200)
        assertFalse(invalid.isValid())
        val fallback = DirectModeConfigBuilder.build(
            identity,
            null,
            AppSettings(),
            BaseModeCatalog.AUTOWARP,
            emptyList(),
            invalid,
        )
        assertTrue(fallback.getBoolean("awgStealth"))
        assertEquals("compact", fallback.getString("i1Preset"))
        assertEquals("", fallback.getJSONObject("awg").getString("i1"))
        val custom = ParsedVpnConfig(
            label = "custom",
            privateKey = key,
            peerPublicKey = peer,
            endpoint = "198.51.100.10:51820",
            addressV4 = "10.0.0.2",
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, i1 = "<r 4>"),
        )
        val customCfg = DirectModeConfigBuilder.build(identity, custom, AppSettings(), BaseModeCatalog.AUTOWARP, emptyList(), profile)
        assertEquals("<r 4>", customCfg.getJSONObject("awg").getString("i1"))
    }

    @Test
    fun masqueConfigAndAddressHelpers() {
        val identity = """{"ipv4":"172.16.0.2/32","ipv6":"2606:4700::2/128"}"""
        assertEquals("172.16.0.2" to "2606:4700::2", WarpEngine.extractIdentityAddress(identity))
        assertEquals("172.16.0.2" to null, WarpEngine.extractIdentityAddress("""{"ipv4":"172.16.0.2"}"""))
        assertEquals("1.2.3.4" to null, WarpEngine.sanitizeMasqueEndpoint("1.2.3.4:443"))
        assertEquals(null to null, WarpEngine.sanitizeMasqueEndpoint("1.2.3.4:2408"))
        assertEquals(null to "2606:4700::1", WarpEngine.sanitizeMasqueEndpoint("[2606:4700::1]:443"))
        assertEquals("162.159.198.1" to null, WarpEngine.sanitizeMasqueEndpoint("162.159.198.1"))

        val config = JSONObject(WarpEngine.buildMasqueConfig(AppSettings(warpDnsPreset = "google"), identity))
        assertEquals("http3", config.getString("transport"))
        assertEquals("auto", config.getString("ipPolicy"))
        assertEquals("full_custom", config.getString("dnsMode"))
        assertEquals("https://dns.google/dns-query", config.getString("customDnsEndpoint"))
        assertFalse(config.has("sni"))
        assertFalse(config.has("customEndpointV4"))

        val h2 = JSONObject(
            WarpEngine.buildMasqueConfig(
                AppSettings(masqueTransport = "http2", warpIpv4Only = true, masqueSni = "edge.example"),
                identity,
            ),
        )
        assertEquals("http2", h2.getString("transport"))
        assertEquals("ipv4_only", h2.getString("ipPolicy"))
        assertEquals("standard", h2.getString("dnsMode"))
        assertEquals("edge.example", h2.getString("sni"))

        val v4OnlyIdentity = JSONObject(WarpEngine.buildMasqueConfig(AppSettings(), """{"ipv4":"172.16.0.2"}"""))
        assertEquals("ipv4_only", v4OnlyIdentity.getString("ipPolicy"))

        assertFalse(MasqueSmartDns.usesVirtualDns(AppSettings()))
        val smart = JSONObject(WarpEngine.buildMasqueConfig(AppSettings(masqueSmartDns = true), identity))
        assertEquals("selective", smart.getString("dnsMode"))
        assertEquals("custom", smart.getString("dnsPreset"))
        assertEquals("https://d.webshiftvpn.ru/dns-query", smart.getString("customDnsEndpoint"))
        assertEquals("game_auto", smart.getString("gamesDnsPreset"))
        assertEquals(2, smart.getJSONArray("enabledDnsCategories").length())
        assertTrue(smart.getJSONArray("customSmartDomains").length() > 20)
        assertEquals("nullsproxy", smart.getJSONArray("domainRules").getJSONObject(0).getString("target"))
        val aiCustom = JSONObject(
            WarpEngine.buildMasqueConfig(
                AppSettings(masqueSmartDns = true, masqueDnsCategories = "ai", smartDnsProvider = "dnsai"),
                identity,
            ),
        )
        assertEquals("https://dns.dns-ai.ru/dns-query", aiCustom.getString("customDnsEndpoint"))
        val ownDoh = JSONObject(
            WarpEngine.buildMasqueConfig(
                AppSettings(
                    masqueSmartDns = true,
                    masqueDnsCategories = "music",
                    smartDnsProvider = "custom",
                    smartDnsCustomUrl = "https://dns.example.org/dns-query",
                ),
                identity,
            ),
        )
        assertEquals("https://dns.example.org/dns-query", ownDoh.getString("customDnsEndpoint"))
        assertTrue(ownDoh.getJSONArray("customSmartDomains").length() > 10)
        assertTrue(MasqueSmartDns.usesVirtualDns(AppSettings(masqueSmartDns = true)))
        assertEquals("games,social", MasqueSmartDns.toggleCategory("ai,games", "ai").let { MasqueSmartDns.toggleCategory(it, "social") })
        val customSmart = JSONObject(
            WarpEngine.buildMasqueConfig(
                AppSettings(
                    masqueSmartDns = true,
                    masqueDnsCategories = "",
                    masqueSmartDomains = "example.org, sub.example.net",
                    warpDnsPreset = "quad9",
                ),
                identity,
            ),
        )
        assertEquals("full_custom", customSmart.getString("dnsMode"))
        assertEquals("https://dns.quad9.net/dns-query", customSmart.getString("customDnsEndpoint"))
        assertEquals(2, customSmart.getJSONArray("customSmartDomains").length())
    }

    @Test
    fun appConfigKeepsModeSettings() {
        val settings = AppSettings(
            baseMode = "hybrid",
            warpEndpointPreset = "custom",
            customWarpEndpoint = "198.51.100.1:2408",
            awgJunkPreset = "strong",
            awgI1Preset = "full",
            warpIpv4Only = true,
            masqueTransport = "http2",
            masqueSni = "example.com",
            warpDnsPreset = "quad9",
            hybridWarpFallback = false,
            hybridWarpSplit = false,
            hybridYoutubeWarp = false,
            hybridSplitDomains = "example.com",
            hybridBypassDomains = "vk.com",
            masqueSmartDns = true,
            masqueDnsCategories = "ai,games",
            masqueSmartDomains = "example.org",
            smartDnsProvider = "wlrus",
            smartDnsCustomUrl = "https://dns.example.org/dns-query",
            modeAutoResult = "awg",
            modeAutoReason = "Проверка каналов",
        )
        val back = AppConfig.fromJson(JSONObject(AppConfig(settings = settings).toJson().toString())).settings
        assertEquals("hybrid", back.baseMode)
        assertEquals("custom", back.warpEndpointPreset)
        assertEquals("198.51.100.1:2408", back.customWarpEndpoint)
        assertEquals("strong", back.awgJunkPreset)
        assertEquals("full", back.awgI1Preset)
        assertTrue(back.warpIpv4Only)
        assertEquals("http2", back.masqueTransport)
        assertEquals("example.com", back.masqueSni)
        assertEquals("quad9", back.warpDnsPreset)
        assertFalse(back.hybridWarpFallback)
        assertFalse(back.hybridWarpSplit)
        assertFalse(back.hybridYoutubeWarp)
        assertEquals("example.com", back.hybridSplitDomains)
        assertEquals("vk.com", back.hybridBypassDomains)
        assertTrue(back.masqueSmartDns)
        assertEquals("ai,games", back.masqueDnsCategories)
        assertEquals("example.org", back.masqueSmartDomains)
        assertEquals("wlrus", back.smartDnsProvider)
        assertEquals("https://dns.example.org/dns-query", back.smartDnsCustomUrl)
        assertEquals("awg", back.modeAutoResult)
        assertEquals("Проверка каналов", back.modeAutoReason)

        val sanitized = AppConfig.fromJson(
            JSONObject()
                .put("settings", JSONObject()
                    .put("baseMode", "bogus")
                    .put("warpEndpointPreset", "bogus")
                    .put("awgJunkPreset", "bogus")
                    .put("awgI1Preset", "bogus")
                    .put("masqueTransport", "bogus")
                    .put("masqueDnsCategories", "ai,bogus,games")
                    .put("smartDnsProvider", "bogus")
                    .put("smartDnsCustomUrl", "ftp://bad")
                    .put("warpDnsPreset", "bogus")),
        ).settings
        assertEquals("base", sanitized.baseMode)
        assertEquals("auto", sanitized.warpEndpointPreset)
        assertEquals("auto", sanitized.awgJunkPreset)
        assertEquals("auto", sanitized.awgI1Preset)
        assertEquals("auto", sanitized.masqueTransport)
        assertEquals("auto", sanitized.warpDnsPreset)
        assertEquals("ai,games", sanitized.masqueDnsCategories)
        assertEquals("webshift", sanitized.smartDnsProvider)
        assertEquals("", sanitized.smartDnsCustomUrl)
        listOf("warp", "awg", "autowarp").forEach { legacy ->
            val migrated = AppConfig.fromJson(
                JSONObject().put("settings", JSONObject().put("baseMode", legacy)),
            ).settings
            assertEquals("autowarp", migrated.baseMode)
        }
        val masqueMode = AppConfig.fromJson(
            JSONObject().put("settings", JSONObject().put("baseMode", "masque")),
        ).settings
        assertEquals("masque", masqueMode.baseMode)
    }
}
