package dev.framecraft.app.data

import dev.framecraft.app.connect.DnsCatalog
import org.json.JSONObject

internal fun decodeAppSettingsTail(
    base: AppSettings,
    s: JSONObject,
    oldVersion: Int,
    routing: SplitTunnel,
): AppSettings = base.copy(
        mozillaServer = s.optString("mozillaServer", "").trim().take(253),
        mozillaCountry = s.optString("mozillaCountry", "").trim().uppercase()
            .takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }.orEmpty(),
        mozillaTransport = dev.framecraft.app.connect.BaseModeCatalog.normalizeMozillaTransport(
            s.optString("mozillaTransport", "h2"),
        ),
        mozillaIpVersion = dev.framecraft.app.connect.BaseModeCatalog.normalizeMozillaIpVersion(
            s.optString("mozillaIpVersion", "auto"),
        ),
        mozillaUpstreamConnections = s.optInt("mozillaUpstreamConnections", 1).coerceIn(1, 16),
        mozillaMaxConnections = s.optInt("mozillaMaxConnections", 256).coerceIn(0, 4096),
        mozillaIdleSleepMinutes = s.optInt("mozillaIdleSleepMinutes", 0).let { value ->
            if (oldVersion < 10 && value == 15) 0 else value
        }.coerceIn(0, 1440),
        mozillaSwitchThresholdPercent = s.optInt("mozillaSwitchThresholdPercent", 95).coerceIn(1, 100),
        mozillaApiRelay = s.optString("mozillaApiRelay", "").trim().take(512),
        mozillaApiRelayEnabled = s.optBoolean("mozillaApiRelayEnabled", false),
        mozillaApiRelayEch = dev.framecraft.app.connect.BaseModeCatalog.normalizeMozillaEch(
            s.optString("mozillaApiRelayEch", "on"),
        ),
        mozillaApiRelayEchConfig = s.optString("mozillaApiRelayEchConfig", "").trim().take(1024),
        mozillaGuardianEndpoint = s.optString("mozillaGuardianEndpoint", "https://vpn.mozilla.org").trim()
            .ifBlank { "https://vpn.mozilla.org" }.take(253),
        mozillaGuardianEndpointCustom = if (s.has("mozillaGuardianEndpointCustom")) {
            s.optBoolean("mozillaGuardianEndpointCustom", false)
        } else {
            s.optString("mozillaGuardianEndpoint", "").trim()
                .let { it.isNotEmpty() && it != "https://vpn.mozilla.org" }
        },
        mozillaHelloSplit = dev.framecraft.app.connect.BaseModeCatalog.normalizeMozillaHelloSplit(
            s.optString("mozillaHelloSplit", "auto"),
        ),
        mozillaEdge = s.optString("mozillaEdge", "").trim().take(128),
        mozillaUpstreamProxy = s.optString("mozillaUpstreamProxy", "").trim().take(253),
        mozillaUpstreamProxyEnabled = s.optBoolean("mozillaUpstreamProxyEnabled", false),
        mozillaUpstreamProxyType = dev.framecraft.app.connect.BaseModeCatalog.normalizeMozillaProxyType(
            s.optString("mozillaUpstreamProxyType", ""),
        ),
        mozillaUpstreamProxyUsername = s.optString("mozillaUpstreamProxyUsername", "").trim().take(255),
        mozillaUpstreamProxyPassword = s.optString("mozillaUpstreamProxyPassword", "").trim().take(255),
        mozillaDnsServers = s.optJSONArray("mozillaDnsServers")?.let { a ->
            List(a.length()) { i -> a.optString(i).trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(8)
        } ?: listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query", "https://9.9.9.9/dns-query"),
        mozillaDnsFallbackToSystem = s.optBoolean("mozillaDnsFallbackToSystem", true),
        mozillaVerbose = s.optBoolean("mozillaVerbose", false),
        psiphonMode = dev.framecraft.app.connect.PsiphonCatalog.normalizeMode(
            s.optString("psiphonMode", "auto"),
        ),
        psiphonRegion = dev.framecraft.app.connect.PsiphonCatalog.normalizeRegion(
            s.optString("psiphonRegion", "auto"),
        ),
        psiphonDeviceRegion = dev.framecraft.app.connect.PsiphonCatalog.normalizeDeviceRegion(
            s.optString("psiphonDeviceRegion", "RU"),
        ),
        psiphonDnsPreset = dev.framecraft.app.connect.PsiphonCatalog.normalizeDnsPreset(
            s.optString("psiphonDnsPreset", "russia"),
        ),
        psiphonDnsCustom = s.optString("psiphonDnsCustom", "").trim().take(512),
        psiphonCdnEdges = s.optString("psiphonCdnEdges", "").trim().take(1024),
        psiphonCdnSni = s.optString("psiphonCdnSni", "").trim().take(512),
        psiphonWorkerPool = s.optInt("psiphonWorkerPool", 12).coerceIn(4, 32),
        psiphonDisableTactics = s.optBoolean("psiphonDisableTactics", true),
        psiphonInproxy = s.optBoolean("psiphonInproxy", true),
        psiphonUpstreamProxy = s.optString("psiphonUpstreamProxy", "").trim().take(253),
        psiphonViaWarp = s.optBoolean("psiphonViaWarp", false),
        lanternViaWarp = s.optBoolean("lanternViaWarp", false),
        lanternPool = dev.framecraft.app.connect.LanternCatalog.normalizePool(
            s.optString("lanternPool", "global"),
        ),
        lanternDnsRegion = dev.framecraft.app.connect.LanternCatalog.normalizeDnsRegion(
            s.optString("lanternDnsRegion", "russia"),
        ),
        lanternLocale = s.optString("lanternLocale", "").trim().take(35)
            .takeIf { it.matches(Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{2,8})*")) }.orEmpty(),
        lanternServerTag = s.optString("lanternServerTag", "").trim().take(200),
        masqueTransport = s.optString("masqueTransport", "auto").let {
            if (it in setOf("auto", "http3", "http2")) it else "auto"
        },
        masqueSni = s.optString("masqueSni", "").trim().take(253),
        warpDnsPreset = DnsCatalog.normalize(s.optString("warpDnsPreset", "auto")),
        hybridWarpFallback = s.optBoolean("hybridWarpFallback", true),
        hybridWarpSplit = s.optBoolean("hybridWarpSplit", true),
        hybridYoutubeWarp = s.optBoolean("hybridYoutubeWarp", true),
        hybridSplitDomains = s.optString("hybridSplitDomains", "").trim().take(1024),
        hybridBypassDomains = s.optString("hybridBypassDomains", "").trim().take(1024),
        masqueSmartDns = s.optBoolean("masqueSmartDns", false),
        masqueDnsCategories = s.optString("masqueDnsCategories", "ai,games")
            .split(',')
            .map { it.trim().lowercase() }
            .filter { it in setOf("ai", "games", "music", "social", "work_dev") }
            .distinct()
            .joinToString(","),
        masqueSmartDomains = s.optString("masqueSmartDomains", "").trim().take(1024),
        smartDnsProvider = DnsCatalog.normalizeSmart(s.optString("smartDnsProvider", DnsCatalog.DEFAULT_SMART_PROVIDER)),
        smartDnsCustomUrl = DnsCatalog.customSmartUrl(s.optString("smartDnsCustomUrl", "")),
        engineRaceGroups = s.optBoolean("engineRaceGroups", false),
        engineHrr = s.optBoolean("engineHrr", false),
        engineDnsNoFallback = s.optBoolean("engineDnsNoFallback", false),
        engineAiDnsIp = s.optString("engineAiDnsIp", "").trim().take(64),
        engineGameDnsIp = s.optString("engineGameDnsIp", "").trim().take(64),
        engineYoutubeProxyIp = s.optString("engineYoutubeProxyIp", "").trim().take(64),
        engineDomainRules = s.optString("engineDomainRules", "").trim().take(2048),
        modeAutoResult = s.optString("modeAutoResult", ""),
        modeAutoReason = s.optString("modeAutoReason", "").trim().take(200),
        tgProxyEnabled = s.optBoolean("tgProxyEnabled", false),
        tgProxyPort = s.optInt("tgProxyPort", 1443).coerceIn(1024, 65535),
        tgProxySecret = s.optString("tgProxySecret"),
        tgProxyCf = s.optBoolean("tgProxyCf", true),
        tgProxyPort80 = s.optBoolean("tgProxyPort80", false),
        tgProxyWorkers = s.optString("tgProxyWorkers"),
        tgProxyCfDomain = s.optString("tgProxyCfDomain"),
        tgProxyTls = s.optBoolean("tgProxyTls", true),
        tgProxySplit = s.optBoolean("tgProxySplit", true),
        tgProxyPadding = s.optBoolean("tgProxyPadding", true),
        tgProxySplitAll = s.optBoolean("tgProxySplitAll", true),
        tgProxyFingerprint = s.optString("tgProxyFingerprint", "auto"),
        tgProxyFlowseal = s.optBoolean("tgProxyFlowseal", true),
        tgProxyTcpNoDelay = s.optBoolean("tgProxyTcpNoDelay", true),
        tgProxyMediaGateway = s.optInt("tgProxyMediaGateway", 0).coerceIn(0, 2),
        tgProxySafeMedia = s.optBoolean("tgProxySafeMedia", true),
        tgProxyCdnStripe = s.optBoolean("tgProxyCdnStripe", true),
        tgProxyPowerSave = s.optBoolean("tgProxyPowerSave", true),
        tgProxyBufferKb = s.optInt("tgProxyBufferKb", 256).coerceIn(32, 2048),
        tgProxyHttp80 = s.optBoolean("tgProxyHttp80", true),
        tgProxyLan = s.optBoolean("tgProxyLan", false),
        tgProxyPoolSize = s.optInt("tgProxyPoolSize", 4).coerceIn(1, 16),
        tgProxyStandby = s.optInt("tgProxyStandby", 2).coerceIn(1, 4),
        tgProxyVerbose = s.optBoolean("tgProxyVerbose", false),
        tgProxyAutoStart = s.optBoolean("tgProxyAutoStart", false),
        tgProxyAutoStop = s.optBoolean("tgProxyAutoStop", false),
        tgProxySyncVpn = s.optBoolean("tgProxySyncVpn", false),
        tgProxyDohMode = s.optString("tgProxyDohMode", "auto").let {
            if (it in setOf("auto", "system", "cloudflare", "google", "adguard", "quad9", "yandex", "comss", "custom")) it else "auto"
        },
        tgProxyDohUrl = s.optString("tgProxyDohUrl", "").trim().take(512),
        tgProxyTcpMss = s.optInt("tgProxyTcpMss", 0).let { if (it in 0..1460) it else 0 },
        tgProxySplitMode = s.optString("tgProxySplitMode", "auto").let {
            if (it in setOf("auto", "multisplit", "sni_mid")) it else "auto"
        },
        tgProxySplitDelayMs = s.optInt("tgProxySplitDelayMs", 10).coerceIn(0, 50),
        tgProxyRecordFragment = s.optBoolean("tgProxyRecordFragment", true),
        tgProxySocksOptimistic = s.optBoolean("tgProxySocksOptimistic", true),
        tgProxyUplinkMode = s.optInt("tgProxyUplinkMode", -1).coerceIn(-1, 1),
        tgProxySocksUser = s.optString("tgProxySocksUser", "").trim().take(128),
        tgProxySocksPass = s.optString("tgProxySocksPass", "").trim().take(128),
        tgProxyBatteryQos = s.optString("tgProxyBatteryQos", "auto").let {
            if (it in setOf("auto", "off", "moderate", "severe")) it else "auto"
        },
        tgProxyZombieAgeSec = s.optInt("tgProxyZombieAgeSec", 0).let {
            if (it == 0) 0 else it.coerceIn(15, 600)
        },
        tgProxyKeepAliveSec = s.optInt("tgProxyKeepAliveSec", 0).let {
            if (it == 0) 0 else it.coerceIn(15, 120)
        },
        tgProxyIpFamily = s.optString("tgProxyIpFamily", "auto").let {
            if (it in setOf("auto", "ipv4_only", "ipv6_first", "dual_stack")) it else "auto"
        },
        tgProxyHappyEyeballsMs = s.optInt("tgProxyHappyEyeballsMs", 200).coerceIn(100, 1000),
        tgProxyMode = s.optString("tgProxyMode").let { if (it == "remote") "remote" else "local" },
        tgRemoteSourceUrl = s.optString("tgRemoteSourceUrl").trim().takeIf {
            it.startsWith("https://t.me/") || it.startsWith("https://telegram.me/")
        } ?: TG_REMOTE_SOURCE_URL,
        tgRemoteAutoRefresh = if (oldVersion < 8) false else s.optBoolean("tgRemoteAutoRefresh", false),
        tgRemoteExtraSources = s.optString("tgRemoteExtraSources").trim(),
        tgRemoteIntervalMin = s.optInt("tgRemoteIntervalMin", 30).coerceIn(5, 240),
        tgRemoteTimeoutSec = s.optInt("tgRemoteTimeoutSec", 5).coerceIn(3, 12),
        tgRemoteConcurrency = s.optInt("tgRemoteConcurrency", 16).let { if (oldVersion < 9 && it == 8) 16 else it }.coerceIn(1, 50),
        tgRemoteAutoCheck = s.optBoolean("tgRemoteAutoCheck", true),
        tgRemoteHideDead = if (oldVersion < 6) true else s.optBoolean("tgRemoteHideDead", true),
        routing = routing,
        dnsHttpProxyEnabled = s.optBoolean("dnsHttpProxyEnabled", false),
        dnsHttpProxyPort = s.optInt("dnsHttpProxyPort", 8080).coerceIn(1024, 65535),
    )
