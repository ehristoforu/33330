package dev.framecraft.app

import dev.framecraft.app.base.EngineNetwork
import dev.framecraft.app.base.MirrlyConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrlyConfigTest {
    @Test
    fun resolvesDohModes() {
        assertEquals("system_only", MirrlyConfig.resolveDohMode(AppSettings(tgProxyDohMode = "system")))
        assertEquals("cloudflare_clean", MirrlyConfig.resolveDohMode(AppSettings(tgProxyDohMode = "cloudflare")))
        assertEquals("yandex", MirrlyConfig.resolveDohMode(AppSettings(tgProxyDohMode = "yandex")))
        assertEquals("https://doh.example/dns", MirrlyConfig.resolveDohMode(AppSettings(tgProxyDohMode = "custom", tgProxyDohUrl = "https://doh.example/dns")))
        assertEquals("auto", MirrlyConfig.resolveDohMode(AppSettings(tgProxyDohMode = "custom", tgProxyDohUrl = " ")))
        assertEquals("auto", MirrlyConfig.resolveDohMode(AppSettings()))
    }

    @Test
    fun resolvesPowerQosAndAges() {
        assertEquals(2, MirrlyConfig.resolveBatteryQos("auto", false, false))
        assertEquals(1, MirrlyConfig.resolveBatteryQos("auto", true, true))
        assertEquals(0, MirrlyConfig.resolveBatteryQos("auto", true, false))
        assertEquals(0, MirrlyConfig.resolveBatteryQos("off", false, false))
        assertEquals(2, MirrlyConfig.resolveBatteryQos("severe", true, false))
        assertEquals(25, MirrlyConfig.resolveZombieAge(AppSettings(), true))
        assertEquals(75, MirrlyConfig.resolveZombieAge(AppSettings(), false))
        assertEquals(120, MirrlyConfig.resolveZombieAge(AppSettings(tgProxyZombieAgeSec = 120), true))
        assertEquals(25, MirrlyConfig.resolveKeepAlive(AppSettings(), true))
        assertEquals(45, MirrlyConfig.resolveKeepAlive(AppSettings(), false))
    }

    @Test
    fun resolvesTransportAndSplitOptions() {
        val cf = AppSettings(tgProxyCf = true, tgProxyCfDomain = "example.workers.dev")
        assertEquals(0, MirrlyConfig.resolveUplinkMode(cf))
        assertEquals(1, MirrlyConfig.resolveUplinkMode(AppSettings(tgProxyCf = true, tgProxyCfDomain = "")))
        assertEquals(1, MirrlyConfig.resolveUplinkMode(cf.copy(tgProxySocksUser = "u", tgProxyUplinkMode = 1)))
        assertEquals("example.workers.dev", MirrlyConfig.cfDomainFor(cf.copy(tgProxyCfDomain = "", tgProxyWorkers = "w1.example, w2.example")))
        assertEquals("multisplit", MirrlyConfig.splitMode(AppSettings(tgProxySplit = true)))
        assertEquals("sni_mid", MirrlyConfig.splitMode(AppSettings(tgProxySplit = false)))
        assertEquals("IPV6_FIRST", MirrlyConfig.resolveIpFamily(AppSettings(tgProxyIpFamily = "ipv6_first")))
        assertEquals("DUAL_STACK", MirrlyConfig.resolveIpFamily(AppSettings()))
    }

    @Test
    fun networkProfileJsonCarriesTransportAndPreferences() {
        val s = AppSettings(tgProxyIpFamily = "ipv4_only", tgProxyHappyEyeballsMs = 350, tgProxyKeepAliveSec = 30)
        val raw = MirrlyConfig.buildNetworkProfileJson(
            EngineNetwork(isMobile = true, ipv6Only = true, screenOn = false, powerSave = true, generation = 7L),
            s,
        )
        val o = JSONObject(raw)
        assertEquals(1, o.getInt("schema_version"))
        assertEquals(7L, o.getLong("generation"))
        assertEquals("CELLULAR", o.getString("transport"))
        assertTrue(o.getBoolean("metered"))
        assertTrue(o.getBoolean("cellular"))
        assertEquals("POWER_SAVE", o.getString("power_mode"))
        assertEquals(350, o.getInt("happy_eyeballs_delay_ms"))
        assertEquals("IPV4_ONLY", o.getString("ip_family_preference"))
        assertEquals(30, o.getInt("websocket_keep_alive_seconds"))
        assertTrue(o.getJSONObject("transport_sli").has("smoothed_rtt_ms"))
    }
}
