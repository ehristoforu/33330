package dev.framecraft.app.data

import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.XrayCatalog
import org.json.JSONObject

internal fun decodeAppSettings(
    s: JSONObject,
    oldVersion: Int,
    palette: String,
    customSetId: String,
    legacyBridges: String,
    routing: SplitTunnel,
): AppSettings {
    val base = AppSettings(
        theme = s.optString("theme", "dark"),
        palette = palette,
        dynamicColor = s.optBoolean("dynamicColor", false),
        themeColor = dev.framecraft.app.ui.theme.FrameCraftPalette.normalizeColor(
            s.optLong("themeColor", dev.framecraft.app.ui.theme.FrameCraftPalette.DEFAULT_COLOR),
        ),
        themeStyle = dev.framecraft.app.ui.theme.FrameCraftPalette.normalizeStyle(
            s.optString("themeStyle", "monochrome"),
        ),
        pureBlack = s.optBoolean("pureBlack", false),
        interfaceRole = s.optString("interfaceRole", "user"),
        autoSwitchToLogs = s.optBoolean("autoSwitchToLogs", true),
        connectionPipelineEnabled = s.optBoolean("connectionPipelineEnabled", true),
        autoConnect = s.optBoolean("autoConnect", false),
        blockIPv6 = s.optBoolean("blockIPv6", true),
        killSwitch = s.optBoolean("killSwitch", false),
        logLevel = s.optString("logLevel", "info"),
        keepAliveSeconds = s.optInt("keepAliveSeconds", 10),
        vkAccountToken = s.optString("vkAccountToken"),
        maxAccountToken = s.optString("maxAccountToken"),
        netMode = s.optString("netMode", "tunnel").let { if (it == "ray" || it == "xray") "base" else it },
        xrayMode = XrayCatalog.normalizeMode(s.optString("xrayMode", "auto")),
        xrayYandexProxy = s.optBoolean("xrayYandexProxy", true),
        xrayAutoUpdate = s.optBoolean("xrayAutoUpdate", true),
        rayUserMode = RayConfig.normalizeUserMode(s.optString("rayUserMode", RayConfig.USER_AUTO)),
        rayEngine = RayConfig.normalizeEngine(s.optString("rayEngine", RayConfig.ENGINE_AUTO)),
        rayProtection = RayConfig.normalizeProtection(s.optString("rayProtection", RayConfig.PROTECT_NONE)),
        rayWarpTransport = RayConfig.normalizeWarpTransport(s.optString("rayWarpTransport", RayConfig.WARP_MASQUE)),
        rayBalancer = RayConfig.normalizeBalancer(s.optString("rayBalancer", RayConfig.BALANCER_AUTO)),
        raySelectedNode = s.optString("raySelectedNode", "").trim(),
        rayCdnRotate = s.optBoolean("rayCdnRotate", true),
        rayTlsFragment = s.optBoolean("rayTlsFragment", false),
        rayBlockQuic = s.optBoolean("rayBlockQuic", true),
        rayCdnEdges = s.optString("rayCdnEdges", "").trim().take(1024),
        rayAutoExpected = RayConfig.normalizeAutoExpected(s.optInt("rayAutoExpected", 3)),
        rayAutoTolerance = RayConfig.normalizeAutoTolerance(s.optInt("rayAutoTolerance", 300)),
        rayAutoIntervalSec = RayConfig.normalizeAutoInterval(s.optInt("rayAutoIntervalSec", 60)),
        rayUserAgent = s.optString("rayUserAgent", "").trim().take(256),
        rayHwid = s.optBoolean("rayHwid", false),
        rayHwidId = s.optString("rayHwidId", "").trim().take(256),
        rayFilterInclude = s.optString("rayFilterInclude", "").trim().take(2048),
        rayFilterExclude = s.optString("rayFilterExclude", "").trim().take(2048),
        rayFilterProtocols = s.optString("rayFilterProtocols", "").trim().take(512),
        rayDropInsecure = s.optBoolean("rayDropInsecure", false),
        rayRemoteDns = s.optString("rayRemoteDns", "https://1.1.1.1/dns-query").trim().take(256),
        rayRouteRules = s.optString("rayRouteRules", "").trim().take(8192),
        rayMux = RayTuning.normalizeMux(s.optString("rayMux", RayTuning.MUX_OFF)),
        rayMuxCount = RayTuning.normalizeMuxCount(s.optInt("rayMuxCount", 8)),
        raySniff = s.optBoolean("raySniff", true),
        rayFakeDns = s.optBoolean("rayFakeDns", false),
        rayAutoStrategy = RayTuning.normalizeAutoStrategy(s.optString("rayAutoStrategy", RayTuning.STRATEGY_LATENCY)),
        rayAutoTiers = RayTuning.normalizeAutoTiers(s.optString("rayAutoTiers", "")),
        rayAutoBalance = s.optBoolean("rayAutoBalance", false),
        rayAutoBalanceMode = RayTuning.normalizeAutoBalanceMode(s.optString("rayAutoBalanceMode", RayTuning.BALANCE_ROTATE)),
        rayAutoMaxRttMs = RayTuning.normalizeAutoMaxRtt(s.optInt("rayAutoMaxRttMs", 0)),
        rayAutoPinnedNode = RayTuning.normalizePin(s.optString("rayAutoPinnedNode", "")),
        rayAutoConnectivityUrl = RayTuning.normalizeConnectivityUrl(s.optString("rayAutoConnectivityUrl", "")),
        rayAutoStallCheck = s.optBoolean("rayAutoStallCheck", false),
        torTransport = s.optString("torTransport"),
        torBridges = legacyBridges,
        torAutoRepos = s.optJSONArray("torAutoRepos")?.let { a ->
            List(a.length()) { i -> a.optString(i).trim() }.filter { it.isNotEmpty() }.distinct()
        } ?: emptyList(),
        torExit = s.optString("torExit"),
        dnsAutoRepos = s.optJSONArray("dnsAutoRepos")?.let { a ->
            List(a.length()) { i -> a.optString(i).trim() }.filter { it.isNotEmpty() }.distinct()
        } ?: emptyList(),
        hapticsEnabled = s.optBoolean("hapticsEnabled", true),
        torCustomBridgeSetId = customSetId,
        torMasking = s.optBoolean("torMasking", true),
        torPadding = s.optBoolean("torPadding", true),
        torReducedPadding = s.optBoolean("torReducedPadding", false),
        torFirewallPorts = s.optBoolean("torFirewallPorts", false),
        torIatJunk = s.optBoolean("torIatJunk", false),
        keepConnected = s.optBoolean("keepConnected", true),
        wakeLockEnabled = s.optBoolean("wakeLockEnabled", true),
        wifiLockEnabled = s.optBoolean("wifiLockEnabled", true),
        reconnectMaxBackoffSeconds = s.optInt("reconnectMaxBackoffSeconds", 60).coerceIn(5, 300),
        probeEnabled = s.optBoolean("probeEnabled", true),
        autoProbeAfterConnect = s.optBoolean("autoProbeAfterConnect", true),
        autoPickBestProfile = s.optBoolean("autoPickBestProfile", false),
        baseAuto = s.optBoolean("baseAuto", true),
        dnsAuto = if (oldVersion < 8) false else s.optBoolean("dnsAuto", false),
        dnsSpeedMode = s.optString("dnsSpeedMode", "balanced").let { if (it == "fast" || it == "turbo") it else "balanced" },
        baseStrategy = s.optString("baseStrategy"),
        baseStrategyWifi = s.optString("baseStrategyWifi"),
        baseStrategyMobile = s.optString("baseStrategyMobile"),
        baseProbeHost = s.optString("baseProbeHost", "www.youtube.com"),
        baseTestProfile = s.optString("baseTestProfile", "quick"),
        baseTestDomains = s.optJSONArray("baseTestDomains")?.let { a ->
            List(a.length()) { i -> a.optString(i) }.map { it.trim() }.filter { it.isNotEmpty() }
        } ?: emptyList(),
        baseMode = s.optString("baseMode", "base").let {
            when (it.trim().lowercase()) {
                "warp", "awg", "autowarp", "auto-warp", "warp-auto" -> "autowarp"
                "proton", "protonvpn", "proton-vpn", "proton_vpn" -> "proton"
                "mozilla", "mozillavpn", "mozilla-vpn", "mozilla_vpn", "firefox", "fxa" -> "mozilla"
                "psiphon", "psiphonvpn", "psiphon-vpn", "psiphon_vpn" -> "psiphon"
                "lantern", "lanternvpn", "lantern-vpn", "lantern_vpn", "radiance" -> "lantern"
                "masque", "hybrid", "auto" -> it.trim().lowercase()
                else -> "base"
            }
        },
        warpEndpointPreset = s.optString("warpEndpointPreset", "auto").let {
            if (it in setOf("auto", "engage", "anycast-1", "anycast-2", "anycast-3", "custom")) it else "auto"
        },
        customWarpEndpoint = s.optString("customWarpEndpoint", "").trim().take(253),
        awgJunkPreset = s.optString("awgJunkPreset", "auto").let {
            if (it in setOf("auto", "light", "medium", "strong", "aggressive", "off")) it else "auto"
        },
        awgI1Preset = s.optString("awgI1Preset", "auto").let {
            if (it in setOf("auto", "off", "compact", "full", "dynamic", "dual-dns", "dual-quic")) it else "auto"
        },
        warpIpv4Only = s.optBoolean("warpIpv4Only", false),
        warpBackgroundScan = s.optBoolean("warpBackgroundScan", false),
        baseExitCountries = dev.framecraft.app.connect.BaseExitPolicy.serialize(
            dev.framecraft.app.connect.BaseExitPolicy.parse(s.optString("baseExitCountries", "")),
        ),
        baseExitCountriesExclude = s.optBoolean("baseExitCountriesExclude", false),
        baseExitCheckSeconds = dev.framecraft.app.connect.BaseExitPolicy.normalizeCheckSeconds(
            s.optInt("baseExitCheckSeconds", 60),
        ),
        aetherProtocol = dev.framecraft.app.connect.BaseModeCatalog.normalizeAetherProtocol(
            s.optString("aetherProtocol", "gool"),
        ),
        aetherNat64 = dev.framecraft.app.connect.BaseModeCatalog.normalizeAetherNat64(
            s.optString("aetherNat64", "auto"),
        ),
        aetherScan = dev.framecraft.app.connect.BaseModeCatalog.normalizeAetherScan(
            s.optString("aetherScan", "balanced"),
        ),
        protonServerId = s.optString("protonServerId", "").trim().take(160),
        protonServerCountry = s.optString("protonServerCountry", "").trim().uppercase()
            .takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }.orEmpty(),
        protonProtocol = dev.framecraft.app.connect.BaseModeCatalog.normalizeProtonProtocol(
            s.optString("protonProtocol", "auto"),
        ),
        protonMtu = s.optInt("protonMtu", 1420).coerceIn(576, 1500),
        protonPort = s.optInt("protonPort", 51820).let { if (it in 1..65535) it else 51820 },
        protonIpv6 = s.optBoolean("protonIpv6", true),
        protonKeepalive = s.optBoolean("protonKeepalive", false),
        protonRandomTrailers = s.optBoolean("protonRandomTrailers", false),
        protonDisableCookies = s.optBoolean("protonDisableCookies", true),
        protonI1Domain = s.optString("protonI1Domain", "").trim().take(253),
        protonI1Packet = s.optString("protonI1Packet", "").trim().take(4096),
        protonJunkPreset = s.optString("protonJunkPreset", "site").let {
            if (it in setOf("site", "boost", "custom", "off")) it else "site"
        },
        protonJc = s.optInt("protonJc", 3).coerceIn(0, 128),
        protonJmin = s.optInt("protonJmin", 1).coerceIn(0, 1280),
        protonJmax = s.optInt("protonJmax", 3).coerceIn(0, 1280),
    )
    return decodeAppSettingsTail(base, s, oldVersion, routing)
}
