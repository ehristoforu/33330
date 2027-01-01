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

class ModeMasqueTest {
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
