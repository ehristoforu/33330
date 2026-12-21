package dev.framecraft.app.base

import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import org.json.JSONObject

internal fun flag(value: Boolean): Int = if (value) 1 else 0

data class EngineNetwork(
    val isMobile: Boolean = false,
    val ipv6Only: Boolean = false,
    val screenOn: Boolean = true,
    val powerSave: Boolean = false,
    val generation: Long = 1L,
)

object MirrlyConfig {

    fun resolveDohMode(s: AppSettings): String = when (s.tgProxyDohMode) {
        "system" -> "system_only"
        "cloudflare" -> "cloudflare_clean"
        "google" -> "google"
        "adguard" -> "adguard"
        "quad9" -> "quad9"
        "yandex" -> "yandex"
        "comss" -> "comss"
        "custom" -> s.tgProxyDohUrl.trim().ifBlank { "auto" }
        else -> "auto"
    }

    fun resolveBatteryQos(mode: String, activeScreen: Boolean, saving: Boolean): Int = when (mode) {
        "off" -> 0
        "moderate" -> 1
        "severe" -> 2
        else -> when {
            !activeScreen -> 2
            saving -> 1
            else -> 0
        }
    }

    fun resolveZombieAge(s: AppSettings, isMobile: Boolean): Int =
        s.tgProxyZombieAgeSec.takeIf { it > 0 } ?: if (isMobile) 25 else 75

    fun resolveKeepAlive(s: AppSettings, isMobile: Boolean): Int =
        s.tgProxyKeepAliveSec.takeIf { it > 0 } ?: if (isMobile) 25 else 45

    fun resolveIpFamily(s: AppSettings): String = when (s.tgProxyIpFamily) {
        "ipv4_only" -> "IPV4_ONLY"
        "ipv6_first" -> "IPV6_FIRST"
        else -> "DUAL_STACK"
    }

    fun cfDomainFor(s: AppSettings): String =
        s.tgProxyCfDomain.trim().ifBlank {
            s.tgProxyWorkers.split(',', ';', ' ').firstOrNull { it.isNotBlank() }.orEmpty().trim()
        }

    fun resolveUplinkMode(s: AppSettings): Int {
        if (s.tgProxyUplinkMode == 0 || s.tgProxyUplinkMode == 1) return s.tgProxyUplinkMode
        return if (s.tgProxyCf && cfDomainFor(s).isBlank()) 1 else 0
    }

    fun splitMode(s: AppSettings): String = when (s.tgProxySplitMode) {
        "multisplit" -> "multisplit"
        "sni_mid" -> "sni_mid"
        else -> if (s.tgProxySplit) "multisplit" else "sni_mid"
    }

    fun buildNetworkProfileJson(net: EngineNetwork, s: AppSettings): String {
        val transport = if (net.isMobile) "CELLULAR" else "WIFI"
        val powerMode = when {
            net.powerSave -> "POWER_SAVE"
            !net.screenOn -> "SCREEN_OFF"
            else -> "ACTIVE"
        }
        return JSONObject().apply {
            put("schema_version", 1)
            put("generation", net.generation.coerceAtLeast(1L))
            put("validated", true)
            put("suspended", false)
            put("metered", net.isMobile)
            put("roaming", false)
            put("congested", false)
            put("transport", transport)
            put("cellular", net.isMobile)
            put("wifi", !net.isMobile)
            put("estimated_down_kbps", 0)
            put("estimated_up_kbps", 0)
            put("screen_on", net.screenOn)
            put("power_save_mode", net.powerSave)
            put("power_mode", powerMode)
            put("transport_sli", JSONObject().apply {
                put("measured_at_ms", 0L)
                put("smoothed_rtt_ms", -1L)
                put("jitter_ms", 0L)
                put("success_rate_percent", 100)
                put("downstream_bps", 0L)
                put("upstream_bps", 0L)
                put("bufferbloat_ms", 0L)
            })
            put("happy_eyeballs_delay_ms", s.tgProxyHappyEyeballsMs.coerceIn(100, 1000))
            put("ip_family_preference", resolveIpFamily(s))
            put("websocket_keep_alive_seconds", resolveKeepAlive(s, net.isMobile))
        }.toString()
    }

    fun applyNetworkProfile(library: MirrlyLibrary, net: EngineNetwork, s: AppSettings) {
        val payload = buildNetworkProfileJson(net, s)
        if (runCatching { library.SetNetworkProfileJson(payload) }.getOrDefault(-1) != 0) {
            runCatching { library.SetNetworkProfile(flag(net.isMobile)) }
        }
    }


}
