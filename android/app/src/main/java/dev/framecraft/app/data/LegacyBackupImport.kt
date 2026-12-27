package dev.framecraft.app.data

import dev.framecraft.app.connect.DnsCatalog
import org.json.JSONArray
import org.json.JSONObject

data class LegacyBackupResult(
    val format: String,
    val settings: AppSettings,
    val imported: Int,
)

object LegacyBackupImport {
    private val legacyKeys = setOf(
        "byedpi_cmd_args", "warp_routing_mode", "tg_ws_disable_secure", "tgCfEnabled",
        "tgHttp80Enabled", "tgPoolSize", "tgBufferKb", "lanProxyEnabled", "warpEndpointPreset",
    )

    fun detect(root: JSONObject): String? {
        if (root.optString("app").trim().lowercase() == "velamirel") return "velamirel"
        val settings = root.optJSONObject("settings") ?: return null
        if (legacyKeys.any { settings.has(it) }) return "velamirel_legacy"
        if (settings.has("warp_manual_endpoint") || settings.has("tg_ws_autostart")) return "velamirel_legacy"
        return null
    }

    fun apply(current: AppSettings, root: JSONObject): LegacyBackupResult {
        val settings = root.optJSONObject("settings") ?: root
        var next = current
        var count = 0

        fun bool(vararg keys: String, transform: (AppSettings, Boolean) -> AppSettings) {
            for (key in keys) {
                val el = settings.opt(key)
                if (el is Boolean || (el is String && el.equals("true", true)) || el is Number) {
                    val value = when (el) {
                        is Boolean -> el
                        is Number -> el.toInt() != 0
                        else -> el.toString().toBoolean()
                    }
                    next = transform(next, value)
                    count++
                    return
                }
            }
        }

        fun int(vararg keys: String, range: IntRange, transform: (AppSettings, Int) -> AppSettings) {
            for (key in keys) {
                val el = settings.opt(key) ?: continue
                val raw = el.toString().trim().toIntOrNull() ?: continue
                next = transform(next, raw.coerceIn(range.first, range.last))
                count++
                return
            }
        }

        fun text(vararg keys: String, transform: (AppSettings, String) -> AppSettings) {
            for (key in keys) {
                val raw = settings.optString(key, "").trim()
                if (raw.isNotEmpty()) {
                    next = transform(next, raw)
                    count++
                    return
                }
            }
        }

        bool("lanProxyEnabled", "lan_proxy_enabled") { c, v -> c.copy(tgProxyLan = v) }
        bool("tgHttp80Enabled", "tg_ws_disable_secure") { c, v -> c.copy(tgProxyHttp80 = v) }
        bool("tgCfEnabled", "tg_ws_cf_enabled") { c, v -> c.copy(tgProxyCf = v) }
        bool("tgTlsSplit", "telegram_tls_split") { c, v -> c.copy(tgProxySplit = v) }
        bool("tgVerbose", "tg_ws_verbose") { c, v -> c.copy(tgProxyVerbose = v) }
        bool("tgAutostart", "tg_ws_autostart", "autostart") { c, v -> c.copy(tgProxyAutoStart = v) }
        bool("tgAutostop", "tg_ws_autostop") { c, v -> c.copy(tgProxyAutoStop = v) }
        bool("tgSyncWithVpn") { c, v -> c.copy(tgProxySyncVpn = v) }
        bool("autopilotWarpFallback", "autopilot_warp_fallback") { c, v -> c.copy(hybridWarpFallback = v) }
        bool("warpIpv4Only") { c, v -> c.copy(warpIpv4Only = v) }
        int("tgPoolSize", "tg_ws_pool_size", range = 1..16) { c, v -> c.copy(tgProxyPoolSize = v) }
        int("tgBufferKb", "tg_ws_buffer_kb", range = 32..2048) { c, v -> c.copy(tgProxyBufferKb = v) }
        text("tgCfDomain", "tg_ws_cf_domain", "tg_cf_domain") { c, v -> c.copy(tgProxyCfDomain = v.take(253)) }

        val customDoh = settings.optString("customDohUrl", "").ifBlank { settings.optString("doh_custom_url", "") }.trim()
        val dohEnabled = if (settings.has("dohEnabled")) settings.optBoolean("dohEnabled", true) else null
        val provider = settings.optString("dnsProvider", "").ifBlank { settings.optString("doh_provider", "") }.trim().lowercase()
        if (provider.isNotEmpty() || dohEnabled != null || customDoh.isNotEmpty()) {
            val mode = when {
                dohEnabled == false -> "system"
                provider == "custom" && customDoh.isNotEmpty() -> "custom"
                provider in setOf("auto", "cloudflare", "google", "adguard", "quad9", "yandex", "comss") -> provider
                provider == "off" || provider == "system" || provider == "system_only" -> "system"
                customDoh.isNotEmpty() -> "custom"
                else -> null
            }
            if (mode != null) {
                next = next.copy(tgProxyDohMode = mode, tgProxyDohUrl = if (customDoh.length <= 512) customDoh else "")
                count++
            }
        }

        val rawEndpoint = settings.optString("warpEndpointPreset", "").ifBlank {
            settings.optString("warp_manual_endpoint", "")
        }.trim()
        if (rawEndpoint.isNotEmpty()) {
            val known = setOf("auto", "engage", "anycast-1", "anycast-2", "anycast-3", "custom")
            next = when {
                rawEndpoint in known -> next.copy(warpEndpointPreset = rawEndpoint)
                rawEndpoint.contains(":") && rawEndpoint.length <= 253 ->
                    next.copy(warpEndpointPreset = "custom", customWarpEndpoint = rawEndpoint)
                else -> next.copy(warpEndpointPreset = "auto")
            }
            count++
        }
        val customEndpoint = settings.optString("customWarpEndpoint", "").ifBlank {
            settings.optString("warp_manual_endpoint_custom", "")
        }.trim()
        if (customEndpoint.contains(':') && customEndpoint.length <= 253) {
            next = next.copy(warpEndpointPreset = "custom", customWarpEndpoint = customEndpoint)
            count++
        }

        val junk = settings.optString("awgJunkPreset", "")
            .ifBlank { settings.optString("warpAwgJunkPreset", "") }
            .ifBlank { settings.optString("warp_awg_junk_preset", "") }
            .trim()
        if (junk.isNotEmpty()) {
            val mapped = when (junk) {
                "jc4_40_70", "light" -> "light"
                "jc5_100_200", "medium" -> "medium"
                "jc6_50_220", "strong" -> "strong"
                "jc8_24_88", "aggressive" -> "aggressive"
                "off" -> "off"
                else -> "auto"
            }
            next = next.copy(awgJunkPreset = mapped)
            count++
        }
        val i1 = settings.optString("awgI1Preset", "")
            .ifBlank { settings.optString("warpAwgI1Preset", "") }
            .ifBlank { settings.optString("warp_awg_i1_preset", "") }
            .trim()
        if (i1.isNotEmpty()) {
            val mapped = when (i1) {
                "v1_full_quic", "full" -> "full"
                "v2_compact_quic", "compact" -> "compact"
                "v3_dynamic_quic", "dynamic" -> "dynamic"
                "v4_dual_dns_stun", "dual-dns" -> "dual-dns"
                "v5_dual_stun_quic", "dual-quic" -> "dual-quic"
                "off" -> "off"
                else -> "auto"
            }
            next = next.copy(awgI1Preset = mapped)
            count++
        }
        val dnsPreset = settings.optString("warpDnsPreset", "").ifBlank { settings.optString("warp_dns_preset", "") }.trim().lowercase()
        if (dnsPreset.isNotEmpty()) {
            val mapped = when {
                dnsPreset == "auto" -> "auto"
                dnsPreset in setOf("xbox", "astracat") -> "comss"
                DnsCatalog.normalize(dnsPreset) != "auto" -> dnsPreset
                dnsPreset == "malw" -> "malw"
                else -> "auto"
            }
            next = next.copy(warpDnsPreset = mapped)
            count++
        }
        val smartProvider = settings.optString("smartDnsProvider", "").ifBlank { settings.optString("dnsProvider", "") }.trim().lowercase()
        val smartKnown = DnsCatalog.smartProviders.map { it.key } + "custom"
        if (smartProvider in smartKnown) {
            next = next.copy(smartDnsProvider = smartProvider)
            count++
        }
        val transport = settings.optString("masqueTransport", "").trim().lowercase()
        if (transport.isNotEmpty()) {
            next = next.copy(masqueTransport = if (transport in setOf("auto", "http3", "http2")) transport else "auto")
            count++
        }
        val sni = settings.optString("masqueSni", "").trim()
        if (sni.isNotEmpty()) {
            next = next.copy(masqueSni = sni.take(253))
            count++
        }
        val appListMode = settings.optString("appListType", "").ifBlank { settings.optString("applist_type", "") }.trim().lowercase()
        val excluded = settings.optJSONArray("excludedPackages") ?: settings.optJSONArray("excludedApps")
            ?: root.optJSONArray("apps")
        if (excluded != null && excluded.length() > 0) {
            val pkgs = (0 until excluded.length()).mapNotNull { i ->
                excluded.optString(i).trim().takeIf { it.contains('.') && it.length <= 200 }
            }.distinct()
            if (pkgs.isNotEmpty()) {
                val mode = when (appListMode) {
                    "whitelist" -> "include"
                    "disable" -> next.routing.mode
                    else -> "exclude"
                }
                next = next.copy(routing = next.routing.copy(mode = mode, packages = (next.routing.packages + pkgs).distinct()))
                count++
            }
        }
        val domains = settings.optJSONArray("customBypassDomains") ?: settings.optJSONArray("customSplitDomains")
        if (domains != null && domains.length() > 0 && domains.length() < 500) {
            val clean = (0 until domains.length()).mapNotNull { i ->
                RoutingPresets.normalizeDomain(domains.optString(i))
            }.distinct()
            if (clean.isNotEmpty()) {
                next = next.copy(routing = next.routing.copy(domains = (next.routing.domains + clean).distinct()))
                count++
            }
        }
        return LegacyBackupResult("velamirel", next, count)
    }

}
