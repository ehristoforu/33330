package dev.framecraft.app

import dev.framecraft.app.connect.BaseExitPolicy
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.ProtonCache
import dev.framecraft.app.connect.ProtonClient
import dev.framecraft.app.connect.ProtonConfigBuilder
import dev.framecraft.app.connect.ProtonCrypto
import dev.framecraft.app.connect.ProtonI1
import dev.framecraft.app.connect.ProtonProtocol
import dev.framecraft.app.connect.ProtonServer
import dev.framecraft.app.connect.ProtonService
import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtonTest {
    private val server = ProtonServer(
        id = "srv-us",
        name = "US-FREE#2",
        exitCountry = "US",
        entryCountry = "US",
        city = "Los Angeles",
        load = 63,
        score = 4.99,
        entryIp = "89.187.185.161",
        publicKey = "ZEQHDxg/HbjznRvApyBWfUGs6T20Rvy0/DctZk6FvB4=",
    )

    @Test
    fun cryptoDerivesProtonCertificateKey() {
        val key = ProtonCrypto.derive(ByteArray(32) { it.toByte() })
        assertEquals("OJTupJxYCu+BaTV2K+BJVZ1tFEDe3hLmoSXxhB//jm8=", key.privateKeyBase64)
        assertEquals("A6EHv/POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg=", key.publicKeyBase64)
        assertTrue(key.pemPublicKey.startsWith("-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEA"))
        assertTrue(key.pemPublicKey.endsWith("\n-----END PUBLIC KEY-----\n"))
        val generated = ProtonCrypto.generate()
        assertTrue(generated.privateKeyBase64.isNotEmpty())
        assertTrue(generated.pemPublicKey.contains(generated.publicKeyBase64))
    }

    @Test
    fun parsesAndSortsServers() {
        val array = JSONArray()
            .put(server.toJson())
            .put(
                server.copy(id = "srv-nl", name = "NL-FREE#1", exitCountry = "NL", city = "Amsterdam", load = 12).toJson(),
            )
            .put(server.copy(id = "broken", entryIp = "", publicKey = "").toJson())
        val list = ProtonServer.parseList(array)
        assertEquals(2, list.size)
        assertEquals("${CountryLabels.label("US")} (Los Angeles, нагрузка 63%)", server.displayName)
        val cache = ProtonCache("{\"accessToken\":\"x\"}", 100_000L, 10L, list)
        assertEquals(listOf("NL", "US"), cache.countries())
        assertEquals("srv-nl", cache.serversFor("").first().id)
        assertEquals("srv-us", cache.serversFor("US").single().id)
        assertTrue(cache.sessionValid(50_000L, 5_000L))
        assertFalse(cache.sessionValid(96_000L, 5_000L))
        val restored = ProtonCache.fromJson(cache.toJson().toString())
        assertEquals(cache.sessionJson, restored?.sessionJson)
        assertEquals(cache.servers.map { it.id }, restored?.servers?.map { it.id })
    }

    @Test
    fun selectsServerAutoCountryAndExplicit() {
        val servers = listOf(
            server.copy(id = "us-high", load = 80),
            server.copy(id = "us-low", load = 15),
            server.copy(id = "nl-1", name = "NL-FREE#1", exitCountry = "NL", load = 40),
        )
        val cache = ProtonCache("{}", 100_000L, 1L, servers)
        assertEquals("us-low", ProtonService.selectServer(cache, AppSettings())?.id)
        assertEquals("nl-1", ProtonService.selectServer(cache, AppSettings(protonServerCountry = "NL"))?.id)
        assertEquals("us-high", ProtonService.selectServer(cache, AppSettings(protonServerId = "us-high"))?.id)
        assertEquals("nl-1", ProtonService.selectServer(cache, AppSettings(protonServerId = "gone", protonServerCountry = "NL"))?.id)
        assertEquals("us-low", ProtonService.selectServer(cache, AppSettings(protonServerCountry = "JP"))?.id)
    }

    @Test
    fun buildsProtonProtocolVariants() {
        val key = ProtonCrypto.derive(ByteArray(32) { it.toByte() })
        val settings = AppSettings()
        assertEquals(
            listOf(ProtonProtocol.AWG20, ProtonProtocol.AWG30, ProtonProtocol.AWG31, ProtonProtocol.AWG15, ProtonProtocol.WG),
            ProtonConfigBuilder.protocols("auto"),
        )
        assertEquals(listOf(ProtonProtocol.AWG20), ProtonConfigBuilder.protocols("awg20"))
        assertEquals("Proton", BaseModeCatalog.label("proton"))
        assertEquals(BaseModeCatalog.PROTON, BaseModeCatalog.normalize("proton-vpn"))
        assertEquals("auto", BaseModeCatalog.normalizeProtonProtocol("bad"))

        val awg31 = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG31)
        assertEquals("89.187.185.161:51820", awg31.getString("endpoint"))
        assertFalse(awg31.has("endpoints"))
        assertEquals("10.2.0.2", awg31.getString("addressV4"))
        assertEquals("2a07:b944::2:2", awg31.getString("addressV6"))
        assertEquals(1420, awg31.getInt("mtu"))
        assertEquals(-1, awg31.getInt("keepalive"))
        assertEquals("https://warp-api.cfd", ProtonClient.API_BASE)
        assertFalse(awg31.getBoolean("awgStealth"))
        assertEquals(key.privateKeyBase64, awg31.getString("privateKey"))
        assertEquals(server.publicKey, awg31.getString("peerPublicKey"))
        val awg = awg31.getJSONObject("awg")
        assertTrue(awg.getInt("jc") > 0)
        assertEquals(ProtonI1.defaultPacket(), awg.getString("i1"))
        assertTrue(awg.getString("contentPaddingAddition").matches(Regex("\\d+-\\d+")))
        assertTrue(awg.getString("rekeyTimeout").matches(Regex("\\d+-\\d+")))
        assertFalse(awg.getBoolean("randomTrailers"))
        assertTrue(awg.getBoolean("disableCookies"))

        val awg30 = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG30).getJSONObject("awg")
        assertTrue(awg30.getString("maxHandshakeAttempts").matches(Regex("\\d+-\\d+")))
        assertFalse(awg30.getBoolean("randomTrailers"))
        assertFalse(awg30.getBoolean("disableCookies"))

        val awg20 = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG20).getJSONObject("awg")
        assertEquals(ProtonI1.defaultPacket(), awg20.getString("i1"))
        assertEquals("", awg20.getString("contentPaddingAddition"))
        assertEquals(0, awg20.getInt("s1"))
        assertEquals(1, awg20.getInt("h1"))
        assertEquals(4, awg20.getInt("h4"))

        val awg15 = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG15).getJSONObject("awg")
        assertEquals(ProtonI1.defaultPacket(), awg15.getString("i1"))
        assertTrue(awg15.getInt("jc") > 0)
        assertEquals("", awg15.getString("contentPaddingAddition"))

        val wg = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.WG)
        assertFalse(wg.getBoolean("awgStealth"))
        assertFalse(wg.has("endpoints"))
        assertEquals(ProtonI1.defaultPacket(), wg.getJSONObject("awg").getString("i1"))
        assertEquals(0, wg.getJSONObject("awg").getInt("jc"))

        val off = ProtonConfigBuilder.build(server, key, AppSettings(protonJunkPreset = "off"), ProtonProtocol.AWG20)
        assertEquals(0, off.getJSONObject("awg").getInt("jc"))
        assertEquals(ProtonI1.defaultPacket(), off.getJSONObject("awg").getString("i1"))

        val siteDefaults = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG20).getJSONObject("awg")
        assertEquals(3, siteDefaults.getInt("jc"))
        assertEquals(1, siteDefaults.getInt("jmin"))
        assertEquals(3, siteDefaults.getInt("jmax"))
        assertEquals(ProtonI1.defaultPacket(), siteDefaults.getString("i1"))

        val tuned = ProtonConfigBuilder.build(
            server,
            key,
            AppSettings(protonPort = 443, protonMtu = 1380, protonIpv6 = false, protonKeepalive = true, protonDisableCookies = false),
            ProtonProtocol.AWG31,
        )
        assertEquals("89.187.185.161:443", tuned.getString("endpoint"))
        assertFalse(tuned.has("endpoints"))
        assertEquals(1380, tuned.getInt("mtu"))
        assertEquals("", tuned.getString("addressV6"))
        assertEquals(25, tuned.getInt("keepalive"))
        assertFalse(tuned.getJSONObject("awg").getBoolean("disableCookies"))

        val custom = ProtonConfigBuilder.build(
            server,
            key,
            AppSettings(protonJunkPreset = "custom", protonJc = 5, protonJmin = 40, protonJmax = 70),
            ProtonProtocol.AWG15,
        ).getJSONObject("awg")
        assertEquals(5, custom.getInt("jc"))
        assertEquals(40, custom.getInt("jmin"))
        assertEquals(70, custom.getInt("jmax"))

        val generated = ProtonConfigBuilder.build(
            server,
            key,
            AppSettings(protonI1Domain = "example.com"),
            ProtonProtocol.AWG20,
        ).getJSONObject("awg").getString("i1")
        assertTrue(generated.startsWith("<b 0x"))
        assertTrue(generated.length > 100)
        assertTrue(ProtonI1.fromDomain("bad domain") == null)
        assertEquals("example.com", ProtonI1.normalizeDomain(" Example.com "))
    }

    @Test
    fun rotatesServerIpCandidatesFast() {
        val servers = listOf(
            server.copy(id = "us1", name = "US-FREE#1", exitCountry = "US", load = 10),
            server.copy(id = "us2", name = "US-FREE#2", exitCountry = "US", load = 50),
            server.copy(id = "nl1", name = "NL-FREE#1", exitCountry = "NL", load = 5),
            server.copy(id = "nl2", name = "NL-FREE#2", exitCountry = "NL", load = 80),
        )
        val cache = ProtonCache("{}", 100_000L, 1L, servers)
        val settings = AppSettings()
        val first = ProtonService.serverCandidates(cache, settings)
        assertEquals(listOf("nl1", "nl2", "us1", "us2"), first.map { it.id })
        ProtonService.markServerFailed("nl1")
        val second = ProtonService.serverCandidates(cache, settings)
        assertEquals(listOf("us1", "us2", "nl2", "nl1"), second.map { it.id })
        assertEquals(listOf("us1", "us2"), ProtonService.serverCandidates(cache, AppSettings(protonServerCountry = "US")).map { it.id })
        ProtonService.markServerOk("nl1")
    }

    @Test
    fun protonConfigUsesFallbackPortsAndPublicDns() {
        val key = ProtonCrypto.derive(ByteArray(32) { it.toByte() })
        val settings = AppSettings()
        assertEquals(listOf(443, 4500, 500, 1224, 88, 5060, 51820), ProtonConfigBuilder.fallbackPorts)
        assertEquals(listOf(51820, 443, 4500, 500, 1224, 88, 5060), ProtonConfigBuilder.attemptPorts(settings))
        val fast = AppSettings(protonPort = 443)
        assertEquals(listOf(443, 4500, 500, 1224, 88, 5060, 51820), ProtonConfigBuilder.attemptPorts(fast))
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), ProtonConfigBuilder.dnsServers(AppSettings(protonIpv6 = false)))
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
            ProtonConfigBuilder.dnsServers(AppSettings(protonIpv6 = true)),
        )
        assertEquals(
            listOf("8.8.8.8", "8.8.4.4"),
            ProtonConfigBuilder.dnsServers(AppSettings(warpDnsPreset = "google")),
        )
        val overridden = ProtonConfigBuilder.build(server, key, settings, ProtonProtocol.AWG20, portOverride = 443)
        assertEquals("89.187.185.161:443", overridden.getString("endpoint"))
        assertFalse(overridden.has("endpoints"))
    }

    @Test
    fun protonClientAcceptsStringAndObjectSessions() {
        assertEquals("tok-1", ProtonClient.parseSessionValue(ProtonClient.encodeSessionValue("tok-1")))
        val objectSession = JSONObject().put("accessToken", "abc")
        val parsed = ProtonClient.parseSessionValue(ProtonClient.encodeSessionValue(objectSession)) as JSONObject
        assertEquals("abc", parsed.getString("accessToken"))
        assertEquals("tok-2", ProtonClient.parseSessionValue("tok-2"))
        assertEquals("tok-3", ProtonClient.parseSessionValue("\"tok-3\""))
        assertTrue(runCatching { ProtonClient.parseSessionValue("") }.isFailure)
        assertTrue(runCatching { ProtonClient.parseSessionValue("null") }.isFailure)
        assertTrue(runCatching { ProtonClient.encodeSessionValue(JSONObject.NULL) }.isFailure)
    }

    @Test
    fun exitPolicyParsesAndFiltersCountries() {
        assertEquals(listOf("DE", "US"), BaseExitPolicy.parse(" us, de,US,bad,!! "))
        assertEquals("", BaseExitPolicy.serialize(emptyList()))
        assertEquals("DE,US", BaseExitPolicy.serialize(listOf("us", "DE", "US")))
        assertTrue(BaseExitPolicy.accepts(emptyList(), ""))
        assertTrue(BaseExitPolicy.accepts(listOf("DE", "NL"), "de"))
        assertFalse(BaseExitPolicy.accepts(listOf("DE"), "US"))
        assertEquals("Авто", BaseExitPolicy.label(emptyList()))
        assertEquals("DE, NL", BaseExitPolicy.label(listOf("DE", "NL")))
        assertTrue(BaseExitPolicy.countryName("DE").isNotBlank())
        assertTrue(BaseExitPolicy.allCountries().isNotEmpty())
    }
}
