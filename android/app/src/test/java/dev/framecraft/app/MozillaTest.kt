package dev.framecraft.app

import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.MozillaServerList
import dev.framecraft.app.connect.MozillaState
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MozillaTest {
    @Test
    fun modeNormalization() {
        assertEquals(BaseModeCatalog.MOZILLA, BaseModeCatalog.normalize("mozilla"))
        assertEquals(BaseModeCatalog.MOZILLA, BaseModeCatalog.normalize("mozillavpn"))
        assertEquals(BaseModeCatalog.MOZILLA, BaseModeCatalog.normalize("Mozilla-VPN"))
        assertEquals(BaseModeCatalog.MOZILLA, BaseModeCatalog.normalize("firefox"))
        assertEquals(BaseModeCatalog.MOZILLA, BaseModeCatalog.normalize("fxa"))
    }

    @Test
    fun modeUsesNeutralBranding() {
        val option = BaseModeCatalog.option(BaseModeCatalog.MOZILLA)
        assertEquals("Guardian", option.label)
        assertFalse(option.description.contains("Mozilla", ignoreCase = true))
        assertFalse(option.description.contains("Firefox", ignoreCase = true))
    }

    @Test
    fun settingsRoundTrip() {
        val settings = AppSettings(
            baseMode = BaseModeCatalog.MOZILLA,
            mozillaServer = "1.2.3.4:443",
            mozillaCountry = "",
            mozillaTransport = "h3",
            mozillaIpVersion = "ipv6_first",
            mozillaUpstreamConnections = 3,
            mozillaMaxConnections = 512,
            mozillaIdleSleepMinutes = 5,
            mozillaSwitchThresholdPercent = 80,
            mozillaApiRelay = "https://relay.example/",
            mozillaApiRelayEnabled = true,
            mozillaApiRelayEch = "require",
            mozillaApiRelayEchConfig = "cloudflare-ech.com",
            mozillaGuardianEndpoint = "https://vpn.mozilla.org",
            mozillaHelloSplit = "sni",
            mozillaEdge = "203.0.113.0/24",
            mozillaUpstreamProxy = "127.0.0.1:1080",
            mozillaUpstreamProxyEnabled = true,
            mozillaUpstreamProxyType = "socks5",
            mozillaUpstreamProxyUsername = "user",
            mozillaUpstreamProxyPassword = "secret",
            mozillaDnsServers = listOf("https://1.1.1.1/dns-query", "tls://9.9.9.9"),
            mozillaDnsFallbackToSystem = false,
            mozillaVerbose = true,
        )
        val raw = AppConfig(settings = settings).toJson().toString()
        val back = AppConfig.fromJson(JSONObject(raw)).settings
        assertEquals(settings.baseMode, back.baseMode)
        assertEquals(settings.mozillaServer, back.mozillaServer)
        assertEquals(settings.mozillaTransport, back.mozillaTransport)
        assertEquals(settings.mozillaIpVersion, back.mozillaIpVersion)
        assertEquals(settings.mozillaUpstreamConnections, back.mozillaUpstreamConnections)
        assertEquals(settings.mozillaMaxConnections, back.mozillaMaxConnections)
        assertEquals(settings.mozillaIdleSleepMinutes, back.mozillaIdleSleepMinutes)
        assertEquals(settings.mozillaSwitchThresholdPercent, back.mozillaSwitchThresholdPercent)
        assertEquals(settings.mozillaApiRelay, back.mozillaApiRelay)
        assertEquals(settings.mozillaApiRelayEnabled, back.mozillaApiRelayEnabled)
        assertEquals(settings.mozillaApiRelayEch, back.mozillaApiRelayEch)
        assertEquals(settings.mozillaApiRelayEchConfig, back.mozillaApiRelayEchConfig)
        assertEquals(settings.mozillaGuardianEndpoint, back.mozillaGuardianEndpoint)
        assertEquals(settings.mozillaHelloSplit, back.mozillaHelloSplit)
        assertEquals(settings.mozillaEdge, back.mozillaEdge)
        assertEquals(settings.mozillaUpstreamProxy, back.mozillaUpstreamProxy)
        assertEquals(settings.mozillaUpstreamProxyEnabled, back.mozillaUpstreamProxyEnabled)
        assertEquals(settings.mozillaUpstreamProxyType, back.mozillaUpstreamProxyType)
        assertEquals(settings.mozillaUpstreamProxyUsername, back.mozillaUpstreamProxyUsername)
        assertEquals(settings.mozillaUpstreamProxyPassword, back.mozillaUpstreamProxyPassword)
        assertEquals(settings.mozillaDnsServers, back.mozillaDnsServers)
        assertEquals(settings.mozillaDnsFallbackToSystem, back.mozillaDnsFallbackToSystem)
        assertEquals(settings.mozillaVerbose, back.mozillaVerbose)
    }

    @Test
    fun normalizesMozillaFields() {
        val raw = JSONObject()
            .put("baseMode", "mozilla-vpn")
            .put("mozillaTransport", "unknown")
            .put("mozillaIpVersion", "nope")
            .put("mozillaHelloSplit", "bogus")
            .put("mozillaApiRelayEch", "bogus")
            .put("mozillaUpstreamProxyType", "bogus")
            .put("mozillaUpstreamConnections", 0)
            .put("mozillaMaxConnections", -1)
            .put("mozillaIdleSleepMinutes", -5)
            .put("mozillaSwitchThresholdPercent", 200)
        val s = AppConfig.fromJson(JSONObject().put("settings", raw)).settings
        assertEquals(BaseModeCatalog.MOZILLA, s.baseMode)
        assertEquals("h2", s.mozillaTransport)
        assertEquals("auto", s.mozillaIpVersion)
        assertEquals("auto", s.mozillaHelloSplit)
        assertEquals("on", s.mozillaApiRelayEch)
        assertEquals("", s.mozillaUpstreamProxyType)
        assertEquals(1, s.mozillaUpstreamConnections)
        assertEquals(0, s.mozillaMaxConnections)
        assertEquals(0, s.mozillaIdleSleepMinutes)
        assertEquals(100, s.mozillaSwitchThresholdPercent)
    }

    @Test
    fun parsesStateView() {
        val stateJson = JSONObject(
            """
            {
              "config": {"transport":"h3","ip_version":"auto","switch_threshold_percent":90.0,"dns_servers":["https://1.1.1.1/dns-query"]},
              "accounts": [{"id":"a1","email":"user@example.com","name":"user@example.com","status":"ready","active":true,"enabled":true,
                "usage":{"unlimited":false,"limit_bytes":1000,"remaining_bytes":400,"used_bytes":600,"used_percent":60.0}}],
              "active_account_id": "a1",
              "engine": {"running":true,"connected":true,"transport":"h3","quota_limit_bytes":1000,"quota_remaining_bytes":400},
              "server_list": {"countries":[{"code":"US","name":"United States","count":1}],
                "servers":[{"addr":"1.2.3.4:443","country_name":"United States","country_code":"US","city_name":"New York","city_code":"NYC","recommended":false}],
                "selected":"1.2.3.4:443"},
              "signin_proxy": "127.0.0.1:5555"
            }
            """.trimIndent(),
        )
        val state = MozillaState.fromJson(stateJson)
        assertEquals("h3", state.config.transport)
        assertEquals(90.0, state.config.switchThresholdPercent, 0.0)
        assertEquals("user@example.com", state.activeAccount?.email)
        assertEquals(600L, state.activeAccount?.usage?.usedBytes)
        assertEquals(400L, state.engine.quotaRemainingBytes)
        assertEquals("127.0.0.1:5555", state.signInProxy)
        assertEquals("1.2.3.4:443", state.serverList.selected)
        assertEquals(1, state.serverList.serversFor("us").size)
    }

    @Test
    fun emptyServerList() {
        val list = MozillaServerList.fromJson(JSONObject())
        assertTrue(list.servers.isEmpty())
        assertFalse(list.servers.any { it.recommended })
    }

    @Test
    fun hidesRecommendedServerAndAddress() {
        val list = MozillaServerList.fromJson(
            JSONObject(
                """
                {
                  "countries": [{"code":"REC","name":"Recommended","count":1},{"code":"NL","name":"Netherlands","count":1}],
                  "servers": [
                    {"addr":"1.2.3.4:443","country_code":"REC","country_name":"Recommended","recommended":true},
                    {"addr":"5.6.7.8:443","country_code":"NL","country_name":"Netherlands","city_name":"Amsterdam"}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertTrue(list.countries.none { it.code == "REC" })
        assertEquals(1, list.servers.size)
        val label = list.servers[0].displayName
        assertFalse(label.contains("5.6.7.8"))
        assertTrue(label.contains("Нидерланды"))
        assertTrue(label.contains("Amsterdam"))
    }

    @Test
    fun patchCarriesSystemDns() {
        val patch = dev.framecraft.app.connect.mozillaPatch(AppSettings(), listOf("192.168.1.1"))
        val dns = patch.getJSONArray("system_dns")
        assertEquals(1, dns.length())
        assertEquals("192.168.1.1", dns.getString(0))
    }
}
