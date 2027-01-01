package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.XrayCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Server(
    val host: String = "",
    val port: Int = 56000,
    val rawPort: Int = 56003,
    val password: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = Server(
            o.optString("host"), o.optInt("port", 56000),
            o.optInt("rawPort", 56003), o.optString("password"),
        )
    }
}

data class Room(
    val url: String = "",
    val roomId: String = "",
    val token: String = "",
    val userId: String = "",
    val nickname: String = "FrameCraft",
) {
    companion object {
        fun fromJson(o: JSONObject) = Room(
            o.optString("url"), o.optString("roomId"), o.optString("token"),
            o.optString("userId"), o.optString("nickname", "FrameCraft"),
        )
    }
}

data class S3(
    val endpoint: String = "",
    val region: String = "ru-central1",
    val bucket: String = "",
    val prefix: String = "framecraft",
    val accessKey: String = "",
    val secretKey: String = "",
    val sessionId: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = S3(
            o.optString("endpoint"), o.optString("region", "ru-central1"), o.optString("bucket"),
            o.optString("prefix", "framecraft"), o.optString("accessKey"), o.optString("secretKey"),
            o.optString("sessionId"),
        )
    }
}

data class SplitTunnel(
    val mode: String = "off",
    val packages: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject) = SplitTunnel(
            o.optString("mode", "off"),
            o.optJSONArray("packages")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optJSONArray("cidrs")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optJSONArray("domains")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
        )
    }
}

data class BridgeSet(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val bridges: List<String> = emptyList(),
    val source: String = "manual", // profile|imported|manual|legacy
    val profileId: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name)
        put("bridges", JSONArray(bridges))
        put("source", source); put("profileId", profileId)
        put("createdAtMs", createdAtMs); put("updatedAtMs", updatedAtMs)
        put("lastTestedAtMs", lastTestedAtMs); put("lastAliveCount", lastAliveCount)
    }

    companion object {
        fun fromJson(o: JSONObject) = BridgeSet(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name"),
            bridges = o.optJSONArray("bridges")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            source = o.optString("source", "manual"),
            profileId = o.optString("profileId"),
            createdAtMs = o.optLong("createdAtMs"),
            updatedAtMs = o.optLong("updatedAtMs"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
        )
    }
}

data class AutoBridgeCache(
    val bridges: List<String> = emptyList(),
    val fetchedAtMs: Long = 0L,
    val source: String = "", // moat|page|webview
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("bridges", JSONArray(bridges)); put("fetchedAtMs", fetchedAtMs)
        put("source", source); put("lastTestedAtMs", lastTestedAtMs)
        put("lastAliveCount", lastAliveCount)
    }

    companion object {
        fun fromJson(o: JSONObject) = AutoBridgeCache(
            bridges = o.optJSONArray("bridges")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            fetchedAtMs = o.optLong("fetchedAtMs"),
            source = o.optString("source"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
        )
    }
}

data class DnsAutoCache(
    val keys: List<String> = emptyList(),
    val fetchedAtMs: Long = 0L,
    val source: String = "",
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
    val skippedLocked: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("keys", JSONArray(keys))
        put("fetchedAtMs", fetchedAtMs)
        put("source", source)
        put("lastTestedAtMs", lastTestedAtMs)
        put("lastAliveCount", lastAliveCount)
        put("skippedLocked", skippedLocked)
    }

    companion object {
        fun fromJson(o: JSONObject) = DnsAutoCache(
            keys = o.optJSONArray("keys")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            fetchedAtMs = o.optLong("fetchedAtMs"),
            source = o.optString("source"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
            skippedLocked = o.optInt("skippedLocked"),
        )
    }
}

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val server: Server = Server(),
    val carrier: String = "turn",
    val provider: String = "vk",
    val authMode: String = "account",
    val invite: String = "",
    val protocol: String = "turn",
    val method: String = "raw",
    val carrierConfig: String = "",
    val mode: String = "raw",
    val obfs: String = "rtp-chacha",
    val wrapSalt: String = "",
    val workers: Int = 9,
    val transport: String = "udp",
    val dns: List<String> = listOf("1.1.1.1", "1.0.0.1"),
    val mtu: Int = 1280,
    val room: Room = Room(),
    val s3: S3 = S3(),
    val vkAccessToken: String = "",
    val maxToken: String = "",
    val jitsiRoom: String = "",
    val turnUrls: List<String> = emptyList(),
    val turnUser: String = "",
    val turnPass: String = "",
    val split: SplitTunnel = SplitTunnel(),
    val torTransport: String = "",
    val torBridges: String = "",
    val torExit: String = "",
    val torBridgeSetId: String = "",
    val torBridgeGroup: String = "",
    val preferTeams: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name)
        put("server", server.toJson())
        put("carrier", carrier); put("provider", provider)
        put("authMode", authMode)
        put("invite", invite); put("protocol", protocol); put("method", method)
        if (carrierConfig.isNotBlank()) put("carrierConfig", carrierConfig)
        put("mode", mode); put("obfs", obfs)
        put("wrapSalt", wrapSalt)
        put("workers", workers); put("transport", transport)
        put("dns", JSONArray(dns)); put("mtu", mtu)
        put("room", room.toJson()); put("s3", s3.toJson())
        put("vkAccessToken", vkAccessToken)
        put("maxToken", maxToken); put("jitsiRoom", jitsiRoom)
        put("turnUrls", JSONArray(turnUrls))
        put("turnUser", turnUser); put("turnPass", turnPass)
        put("split", split.toJson())
        put("torTransport", torTransport); put("torBridges", torBridges); put("torExit", torExit)
        put("torBridgeSetId", torBridgeSetId); put("torBridgeGroup", torBridgeGroup)
        if (preferTeams) put("preferTeams", true)
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name"),
            server = Server.fromJson(o.optJSONObject("server") ?: JSONObject()),
            carrier = o.optString("carrier", "turn"),
            provider = o.optString("provider", "vk"),
            authMode = o.optString("authMode").ifBlank { defaultAuthMode(o.optString("provider", "vk")) },
            invite = o.optString("invite"),
            protocol = o.optString("protocol").ifBlank { "turn" }.let {
                if (it.equals("fc" + "tt", ignoreCase = true)) "turn" else it
            },
            method = o.optString("method").ifBlank { "raw" },
            carrierConfig = o.optString("carrierConfig"),
            mode = o.optString("mode", "raw"),
            obfs = o.optString("obfs", "rtp-chacha"),
            wrapSalt = o.optString("wrapSalt"),
            workers = o.optInt("workers", 9),
            transport = o.optString("transport", "udp"),
            dns = o.optJSONArray("dns")?.let { a -> List(a.length()) { a.optString(it) } }
                ?: listOf("1.1.1.1", "1.0.0.1"),
            mtu = o.optInt("mtu", 1280),
            room = Room.fromJson(o.optJSONObject("room") ?: JSONObject()),
            s3 = S3.fromJson(o.optJSONObject("s3") ?: JSONObject()),
            vkAccessToken = o.optString("vkAccessToken"),
            maxToken = o.optString("maxToken"),
            jitsiRoom = o.optString("jitsiRoom"),
            turnUrls = o.optJSONArray("turnUrls")?.let { a -> List(a.length()) { a.optString(it) }.filter { it.isNotBlank() } } ?: emptyList(),
            turnUser = o.optString("turnUser"),
            turnPass = o.optString("turnPass"),
            split = SplitTunnel.fromJson((o.optJSONObject("split") ?: o.optJSONObject("splitTunnel")) ?: JSONObject()),
            torTransport = o.optString("torTransport"),
            torBridges = o.optString("torBridges"),
            torExit = o.optString("torExit"),
            torBridgeSetId = o.optString("torBridgeSetId"),
            torBridgeGroup = o.optString("torBridgeGroup"),
            preferTeams = o.optBoolean("preferTeams", false),
        )
    }
}

private fun defaultAuthMode(provider: String): String = when (provider) {
    "vk-anon" -> "hashes"
    "ok" -> "guest"
    "jitsi" -> "room"
    else -> "account"
}

fun Server.toJson() = JSONObject().apply {
    put("host", host); put("port", port); put("rawPort", rawPort); put("password", password)
}
fun Room.toJson() = JSONObject().apply {
    put("url", url); put("roomId", roomId); put("token", token)
    put("userId", userId); put("nickname", nickname)
}
fun S3.toJson() = JSONObject().apply {
    put("endpoint", endpoint); put("region", region); put("bucket", bucket)
    put("prefix", prefix); put("accessKey", accessKey); put("secretKey", secretKey)
    put("sessionId", sessionId)
}
fun SplitTunnel.toJson() = JSONObject().apply {
    put("mode", mode); put("packages", JSONArray(packages)); put("cidrs", JSONArray(cidrs))
    put("domains", JSONArray(domains))
}
data class AppSettings(
    val theme: String = "dark", // system|light|dark
    val palette: String = "indigo", // indigo|forest|espresso|mono
    val dynamicColor: Boolean = false,
    val themeColor: Long = 0xFFF44847L,
    val themeStyle: String = "monochrome",
    val pureBlack: Boolean = false,
    val interfaceRole: String = "user", // admin|user
    val autoSwitchToLogs: Boolean = true,
    val connectionPipelineEnabled: Boolean = true,
    val autoConnect: Boolean = false,
    val blockIPv6: Boolean = true,
    val killSwitch: Boolean = false,
    val logLevel: String = "info",
    val keepAliveSeconds: Int = 10,
    val vkAccountToken: String = "",
    val maxAccountToken: String = "",
    val netMode: String = "base", // base|tor|tunnel
    val xrayMode: String = "auto",
    val xrayYandexProxy: Boolean = true,
    val xrayAutoUpdate: Boolean = true,
    val rayUserMode: String = RayConfig.USER_AUTO,
    val rayEngine: String = RayConfig.ENGINE_AUTO,
    val rayProtection: String = RayConfig.PROTECT_NONE,
    val rayWarpTransport: String = RayConfig.WARP_MASQUE,
    val rayBalancer: String = RayConfig.BALANCER_AUTO,
    val raySelectedNode: String = "",
    val rayCdnRotate: Boolean = true,
    val rayTlsFragment: Boolean = false,
    val rayBlockQuic: Boolean = true,
    val rayCdnEdges: String = "",
    val rayAutoExpected: Int = 3,
    val rayAutoTolerance: Int = 300,
    val rayAutoIntervalSec: Int = 60,
    val rayUserAgent: String = "",
    val rayHwid: Boolean = false,
    val rayHwidId: String = "",
    val rayFilterInclude: String = "",
    val rayFilterExclude: String = "",
    val rayFilterProtocols: String = "",
    val rayDropInsecure: Boolean = false,
    val rayRemoteDns: String = "https://1.1.1.1/dns-query",
    val rayRouteRules: String = "",
    val rayMux: String = RayTuning.MUX_OFF,
    val rayMuxCount: Int = 8,
    val raySniff: Boolean = true,
    val rayFakeDns: Boolean = false,
    val rayAutoStrategy: String = RayTuning.STRATEGY_LATENCY,
    val rayAutoTiers: String = "",
    val rayAutoBalance: Boolean = false,
    val rayAutoBalanceMode: String = RayTuning.BALANCE_ROTATE,
    val rayAutoMaxRttMs: Int = 0,
    val rayAutoPinnedNode: String = "",
    val rayAutoConnectivityUrl: String = "",
    val rayAutoStallCheck: Boolean = false,
    val torTransport: String = "",
    val torBridges: String = "",
    val torAutoRepos: List<String> = emptyList(),
    val torExit: String = "",
    val dnsAutoRepos: List<String> = emptyList(),
    val hapticsEnabled: Boolean = true,
    val torCustomBridgeSetId: String = "",
    val torMasking: Boolean = true,
    val torPadding: Boolean = true,
    val torReducedPadding: Boolean = false,
    val torFirewallPorts: Boolean = false,
    val torIatJunk: Boolean = false,
    val keepConnected: Boolean = true,
    val wakeLockEnabled: Boolean = true,
    val wifiLockEnabled: Boolean = true,
    val reconnectMaxBackoffSeconds: Int = 60,
    val probeEnabled: Boolean = true,
    val autoProbeAfterConnect: Boolean = true,
    val autoPickBestProfile: Boolean = false,
    val baseAuto: Boolean = true,
    val dnsAuto: Boolean = false,
    val dnsSpeedMode: String = "balanced",
    val baseStrategy: String = "",
    val baseStrategyWifi: String = "",
    val baseStrategyMobile: String = "",
    val baseProbeHost: String = "www.youtube.com",
    val baseTestProfile: String = "quick",
    val baseTestDomains: List<String> = emptyList(),
    val baseMode: String = "base",
    val warpEndpointPreset: String = "auto",
    val customWarpEndpoint: String = "",
    val awgJunkPreset: String = "auto",
    val awgI1Preset: String = "auto",
    val warpIpv4Only: Boolean = false,
    val warpBackgroundScan: Boolean = false,
    val baseExitCountries: String = "",
    val baseExitCountriesExclude: Boolean = false,
    val baseExitCheckSeconds: Int = 60,
    val aetherProtocol: String = "gool",
    val aetherNat64: String = "auto",
    val aetherScan: String = "balanced",
    val protonServerId: String = "",
    val protonServerCountry: String = "",
    val protonProtocol: String = "auto",
    val protonMtu: Int = 1420,
    val protonPort: Int = 51820,
    val protonIpv6: Boolean = true,
    val protonKeepalive: Boolean = false,
    val protonRandomTrailers: Boolean = false,
    val protonDisableCookies: Boolean = true,
    val protonI1Domain: String = "",
    val protonI1Packet: String = "",
    val protonJunkPreset: String = "site",
    val protonJc: Int = 3,
    val protonJmin: Int = 1,
    val protonJmax: Int = 3,
    val mozillaServer: String = "",
    val mozillaCountry: String = "",
    val mozillaTransport: String = "h2",
    val mozillaIpVersion: String = "auto",
    val mozillaUpstreamConnections: Int = 1,
    val mozillaMaxConnections: Int = 256,
    val mozillaIdleSleepMinutes: Int = 0,
    val mozillaSwitchThresholdPercent: Int = 95,
    val mozillaApiRelay: String = "",
    val mozillaApiRelayEnabled: Boolean = false,
    val mozillaApiRelayEch: String = "on",
    val mozillaApiRelayEchConfig: String = "",
    val mozillaGuardianEndpoint: String = "https://vpn.mozilla.org",
    val mozillaGuardianEndpointCustom: Boolean = false,
    val mozillaHelloSplit: String = "auto",
    val mozillaEdge: String = "",
    val mozillaUpstreamProxy: String = "",
    val mozillaUpstreamProxyEnabled: Boolean = false,
    val mozillaUpstreamProxyType: String = "",
    val mozillaUpstreamProxyUsername: String = "",
    val mozillaUpstreamProxyPassword: String = "",
    val mozillaDnsServers: List<String> = listOf(
        "https://1.1.1.1/dns-query",
        "https://8.8.8.8/dns-query",
        "https://9.9.9.9/dns-query",
    ),
    val mozillaDnsFallbackToSystem: Boolean = true,
    val mozillaVerbose: Boolean = false,
    val psiphonMode: String = "auto",
    val psiphonRegion: String = "auto",
    val psiphonDeviceRegion: String = "RU",
    val psiphonDnsPreset: String = "russia",
    val psiphonDnsCustom: String = "",
    val psiphonCdnEdges: String = "",
    val psiphonCdnSni: String = "",
    val psiphonWorkerPool: Int = 12,
    val psiphonDisableTactics: Boolean = true,
    val psiphonInproxy: Boolean = true,
    val psiphonUpstreamProxy: String = "",
    val psiphonViaWarp: Boolean = false,
    val lanternViaWarp: Boolean = false,
    val lanternPool: String = "global",
    val lanternDnsRegion: String = "russia",
    val lanternLocale: String = "",
    val lanternServerTag: String = "",
    val masqueTransport: String = "auto",
    val masqueSni: String = "",
    val warpDnsPreset: String = "auto",
    val hybridWarpFallback: Boolean = true,
    val hybridWarpSplit: Boolean = true,
    val hybridYoutubeWarp: Boolean = true,
    val hybridSplitDomains: String = "",
    val hybridBypassDomains: String = "",
    val masqueSmartDns: Boolean = false,
    val masqueDnsCategories: String = "ai,games",
    val masqueSmartDomains: String = "",
    val smartDnsProvider: String = DnsCatalog.DEFAULT_SMART_PROVIDER,
    val smartDnsCustomUrl: String = "",
    val engineRaceGroups: Boolean = false,
    val engineHrr: Boolean = false,
    val engineDnsNoFallback: Boolean = false,
    val engineAiDnsIp: String = "",
    val engineGameDnsIp: String = "",
    val engineYoutubeProxyIp: String = "",
    val engineDomainRules: String = "",
    val modeAutoResult: String = "",
    val modeAutoReason: String = "",
    val tgProxyEnabled: Boolean = false,
    val tgProxyPort: Int = 1443,
    val tgProxySecret: String = "",
    val tgProxyCf: Boolean = true,
    val tgProxyPort80: Boolean = false,
    val tgProxyWorkers: String = "",
    val tgProxyCfDomain: String = "",
    val tgProxyTls: Boolean = true,
    val tgProxySplit: Boolean = true,
    val tgProxyPadding: Boolean = true,
    val tgProxySplitAll: Boolean = true,
    val tgProxyFingerprint: String = "auto",
    val tgProxyFlowseal: Boolean = true,
    val tgProxyTcpNoDelay: Boolean = true,
    val tgProxyMediaGateway: Int = 0,
    val tgProxySafeMedia: Boolean = true,
    val tgProxyCdnStripe: Boolean = true,
    val tgProxyPowerSave: Boolean = true,
    val tgProxyBufferKb: Int = 256,
    val tgProxyHttp80: Boolean = true,
    val tgProxyLan: Boolean = false,
    val tgProxyPoolSize: Int = 4,
    val tgProxyStandby: Int = 2,
    val tgProxyVerbose: Boolean = false,
    val tgProxyAutoStart: Boolean = false,
    val tgProxyAutoStop: Boolean = false,
    val tgProxySyncVpn: Boolean = false,
    val tgProxyDohMode: String = "auto",
    val tgProxyDohUrl: String = "",
    val tgProxyTcpMss: Int = 0,
    val tgProxySplitMode: String = "auto",
    val tgProxySplitDelayMs: Int = 10,
    val tgProxyRecordFragment: Boolean = true,
    val tgProxySocksOptimistic: Boolean = true,
    val tgProxyUplinkMode: Int = -1,
    val tgProxySocksUser: String = "",
    val tgProxySocksPass: String = "",
    val tgProxyBatteryQos: String = "auto",
    val tgProxyZombieAgeSec: Int = 0,
    val tgProxyKeepAliveSec: Int = 0,
    val tgProxyIpFamily: String = "auto",
    val tgProxyHappyEyeballsMs: Int = 200,
    val tgProxyMode: String = "local",
    val tgRemoteSourceUrl: String = TG_REMOTE_SOURCE_URL,
    val tgRemoteAutoRefresh: Boolean = false,
    val tgRemoteExtraSources: String = "",
    val tgRemoteIntervalMin: Int = 30,
    val tgRemoteTimeoutSec: Int = 5,
    val tgRemoteConcurrency: Int = 16,
    val tgRemoteAutoCheck: Boolean = true,
    val tgRemoteHideDead: Boolean = true,
    val routing: SplitTunnel = SplitTunnel(),
    val dnsHttpProxyEnabled: Boolean = false,
    val dnsHttpProxyPort: Int = 8080,
)

data class ManagedHost(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "root",
    val sshPassword: String = "",
    val sshKey: String = "",
    val hostPin: String = "",
    val adminPort: Int = 56002,
    val adminToken: String = "",
    val adminPin: String = "",
    val dtlsPort: Int = 56001,
    val rawPort: Int = 56003,
    val password: String = "",
    val version: String = "",
    val kind: String = "qwdtt",
    val extra: String = "{}",
    val sudoPassword: String = "",
    val keyPassword: String = "",
    val installed: Boolean = false,
    val profileLink: String = "",
    val groupId: String = "",
    val groupName: String = "",
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("host", host)
        put("sshPort", sshPort); put("sshUser", sshUser); put("sshPassword", sshPassword)
        put("sshKey", sshKey); put("hostPin", hostPin)
        put("adminPort", adminPort); put("adminToken", adminToken); put("adminPin", adminPin)
        put("dtlsPort", dtlsPort); put("rawPort", rawPort)
        put("password", password); put("version", version)
        put("kind", kind); put("extra", extra)
        put("sudoPassword", sudoPassword); put("keyPassword", keyPassword)
        put("installed", installed); put("profileLink", profileLink)
        if (groupId.isNotBlank()) put("groupId", groupId)
        if (groupName.isNotBlank()) put("groupName", groupName)
    }

    companion object {
        fun fromJson(o: JSONObject) = ManagedHost(
            o.optString("id").ifBlank { UUID.randomUUID().toString() },
            o.optString("name"), o.optString("host"),
            o.optInt("sshPort", 22), o.optString("sshUser", "root"),
            o.optString("sshPassword"), o.optString("sshKey"), o.optString("hostPin"),
            o.optInt("adminPort", 56002), o.optString("adminToken"), o.optString("adminPin"),
            o.optInt("dtlsPort", 56001), o.optInt("rawPort", 56003),
            o.optString("password"), o.optString("version"),
            o.optString("kind").ifBlank { "qwdtt" }, o.optString("extra").ifBlank { "{}" },
            o.optString("sudoPassword"), o.optString("keyPassword"),
            o.optBoolean("installed", false), o.optString("profileLink"),
            o.optString("groupId"), o.optString("groupName"),
        )
    }
}

data class AppConfig(
    val version: Int = 10,
    val activeId: String = "",
    val settings: AppSettings = AppSettings(),
    val profiles: List<Profile> = emptyList(),
    val managedHosts: List<ManagedHost> = emptyList(),
    val bridgeSets: List<BridgeSet> = emptyList(),
    val autoBridges: AutoBridgeCache = AutoBridgeCache(),
    val autoDns: DnsAutoCache = DnsAutoCache(),
    val tgRemote: TgRemoteCache = TgRemoteCache(),
    val subscriptions: List<DnsSubscription> = emptyList(),
) {
    fun toJson() = JSONObject().apply {
        put("version", version); put("activeId", activeId)
        put("settings", JSONObject().apply {
            put("theme", settings.theme)
            put("palette", settings.palette)
            put("dynamicColor", settings.dynamicColor)
            put("themeColor", settings.themeColor)
            put("themeStyle", settings.themeStyle)
            put("pureBlack", settings.pureBlack)
            put("interfaceRole", settings.interfaceRole)
            put("autoSwitchToLogs", settings.autoSwitchToLogs)
            put("connectionPipelineEnabled", settings.connectionPipelineEnabled)
            put("autoConnect", settings.autoConnect)
            put("blockIPv6", settings.blockIPv6)
            put("killSwitch", settings.killSwitch)
            put("logLevel", settings.logLevel)
            put("keepAliveSeconds", settings.keepAliveSeconds)
            put("vkAccountToken", settings.vkAccountToken)
            put("maxAccountToken", settings.maxAccountToken)
            put("netMode", settings.netMode)
            put("xrayMode", settings.xrayMode)
            put("xrayYandexProxy", settings.xrayYandexProxy)
            put("xrayAutoUpdate", settings.xrayAutoUpdate)
            put("rayUserMode", settings.rayUserMode)
            put("rayEngine", settings.rayEngine)
            put("rayProtection", settings.rayProtection)
            put("rayWarpTransport", settings.rayWarpTransport)
            put("rayBalancer", settings.rayBalancer)
            put("raySelectedNode", settings.raySelectedNode)
            put("rayCdnRotate", settings.rayCdnRotate)
            put("rayTlsFragment", settings.rayTlsFragment)
            put("rayBlockQuic", settings.rayBlockQuic)
            put("rayCdnEdges", settings.rayCdnEdges)
            put("rayAutoExpected", settings.rayAutoExpected)
            put("rayAutoTolerance", settings.rayAutoTolerance)
            put("rayAutoIntervalSec", settings.rayAutoIntervalSec)
            put("rayUserAgent", settings.rayUserAgent)
            put("rayHwid", settings.rayHwid)
            put("rayHwidId", settings.rayHwidId)
            put("rayFilterInclude", settings.rayFilterInclude)
            put("rayFilterExclude", settings.rayFilterExclude)
            put("rayFilterProtocols", settings.rayFilterProtocols)
            put("rayDropInsecure", settings.rayDropInsecure)
            put("rayRemoteDns", settings.rayRemoteDns)
            put("rayRouteRules", settings.rayRouteRules)
            put("rayMux", settings.rayMux)
            put("rayMuxCount", settings.rayMuxCount)
            put("raySniff", settings.raySniff)
            put("rayFakeDns", settings.rayFakeDns)
            put("rayAutoStrategy", settings.rayAutoStrategy)
            put("rayAutoTiers", settings.rayAutoTiers)
            put("rayAutoBalance", settings.rayAutoBalance)
            put("rayAutoBalanceMode", settings.rayAutoBalanceMode)
            put("rayAutoMaxRttMs", settings.rayAutoMaxRttMs)
            put("rayAutoPinnedNode", settings.rayAutoPinnedNode)
            put("rayAutoConnectivityUrl", settings.rayAutoConnectivityUrl)
            put("rayAutoStallCheck", settings.rayAutoStallCheck)
            put("torTransport", settings.torTransport)
            put("torBridges", settings.torBridges)
            put("torAutoRepos", JSONArray(settings.torAutoRepos))
            put("torExit", settings.torExit)
            put("dnsAutoRepos", JSONArray(settings.dnsAutoRepos))
            put("hapticsEnabled", settings.hapticsEnabled)
            put("torCustomBridgeSetId", settings.torCustomBridgeSetId)
            put("torMasking", settings.torMasking)
            put("torPadding", settings.torPadding)
            put("torReducedPadding", settings.torReducedPadding)
            put("torFirewallPorts", settings.torFirewallPorts)
            put("torIatJunk", settings.torIatJunk)
            put("keepConnected", settings.keepConnected)
            put("wakeLockEnabled", settings.wakeLockEnabled)
            put("wifiLockEnabled", settings.wifiLockEnabled)
            put("reconnectMaxBackoffSeconds", settings.reconnectMaxBackoffSeconds)
            put("probeEnabled", settings.probeEnabled)
            put("autoProbeAfterConnect", settings.autoProbeAfterConnect)
            put("autoPickBestProfile", settings.autoPickBestProfile)
            put("baseAuto", settings.baseAuto)
            put("dnsAuto", settings.dnsAuto)
            put("dnsSpeedMode", settings.dnsSpeedMode)
            put("baseStrategy", settings.baseStrategy)
            put("baseStrategyWifi", settings.baseStrategyWifi)
            put("baseStrategyMobile", settings.baseStrategyMobile)
            put("baseProbeHost", settings.baseProbeHost)
            put("baseTestProfile", settings.baseTestProfile)
            put("baseTestDomains", JSONArray(settings.baseTestDomains))
            put("baseMode", settings.baseMode)
            put("warpEndpointPreset", settings.warpEndpointPreset)
            put("customWarpEndpoint", settings.customWarpEndpoint)
            put("awgJunkPreset", settings.awgJunkPreset)
            put("awgI1Preset", settings.awgI1Preset)
            put("warpIpv4Only", settings.warpIpv4Only)
            put("warpBackgroundScan", settings.warpBackgroundScan)
            put("baseExitCountries", settings.baseExitCountries)
            put("baseExitCountriesExclude", settings.baseExitCountriesExclude)
            put("baseExitCheckSeconds", settings.baseExitCheckSeconds)
            put("aetherProtocol", settings.aetherProtocol)
            put("aetherNat64", settings.aetherNat64)
            put("aetherScan", settings.aetherScan)
            put("protonServerId", settings.protonServerId)
            put("protonServerCountry", settings.protonServerCountry)
            put("protonProtocol", settings.protonProtocol)
            put("protonMtu", settings.protonMtu)
            put("protonPort", settings.protonPort)
            put("protonIpv6", settings.protonIpv6)
            put("protonKeepalive", settings.protonKeepalive)
            put("protonRandomTrailers", settings.protonRandomTrailers)
            put("protonDisableCookies", settings.protonDisableCookies)
            put("protonI1Domain", settings.protonI1Domain)
            put("protonI1Packet", settings.protonI1Packet)
            put("protonJunkPreset", settings.protonJunkPreset)
            put("protonJc", settings.protonJc)
            put("protonJmin", settings.protonJmin)
            put("protonJmax", settings.protonJmax)
            put("mozillaServer", settings.mozillaServer)
            put("mozillaCountry", settings.mozillaCountry)
            put("mozillaTransport", settings.mozillaTransport)
            put("mozillaIpVersion", settings.mozillaIpVersion)
            put("mozillaUpstreamConnections", settings.mozillaUpstreamConnections)
            put("mozillaMaxConnections", settings.mozillaMaxConnections)
            put("mozillaIdleSleepMinutes", settings.mozillaIdleSleepMinutes)
            put("mozillaSwitchThresholdPercent", settings.mozillaSwitchThresholdPercent)
            put("mozillaApiRelay", settings.mozillaApiRelay)
            put("mozillaApiRelayEnabled", settings.mozillaApiRelayEnabled)
            put("mozillaApiRelayEch", settings.mozillaApiRelayEch)
            put("mozillaApiRelayEchConfig", settings.mozillaApiRelayEchConfig)
            put("mozillaGuardianEndpoint", settings.mozillaGuardianEndpoint)
            put("mozillaGuardianEndpointCustom", settings.mozillaGuardianEndpointCustom)
            put("mozillaHelloSplit", settings.mozillaHelloSplit)
            put("mozillaEdge", settings.mozillaEdge)
            put("mozillaUpstreamProxy", settings.mozillaUpstreamProxy)
            put("mozillaUpstreamProxyEnabled", settings.mozillaUpstreamProxyEnabled)
            put("mozillaUpstreamProxyType", settings.mozillaUpstreamProxyType)
            put("mozillaUpstreamProxyUsername", settings.mozillaUpstreamProxyUsername)
            put("mozillaUpstreamProxyPassword", settings.mozillaUpstreamProxyPassword)
            put("mozillaDnsServers", JSONArray(settings.mozillaDnsServers))
            put("mozillaDnsFallbackToSystem", settings.mozillaDnsFallbackToSystem)
            put("mozillaVerbose", settings.mozillaVerbose)
            put("psiphonMode", settings.psiphonMode)
            put("psiphonRegion", settings.psiphonRegion)
            put("psiphonDeviceRegion", settings.psiphonDeviceRegion)
            put("psiphonDnsPreset", settings.psiphonDnsPreset)
            put("psiphonDnsCustom", settings.psiphonDnsCustom)
            put("psiphonCdnEdges", settings.psiphonCdnEdges)
            put("psiphonCdnSni", settings.psiphonCdnSni)
            put("psiphonWorkerPool", settings.psiphonWorkerPool)
            put("psiphonDisableTactics", settings.psiphonDisableTactics)
            put("psiphonInproxy", settings.psiphonInproxy)
            put("psiphonUpstreamProxy", settings.psiphonUpstreamProxy)
            put("psiphonViaWarp", settings.psiphonViaWarp)
            put("lanternViaWarp", settings.lanternViaWarp)
            put("lanternPool", settings.lanternPool)
            put("lanternDnsRegion", settings.lanternDnsRegion)
            put("lanternLocale", settings.lanternLocale)
            put("lanternServerTag", settings.lanternServerTag)
            put("masqueTransport", settings.masqueTransport)
            put("masqueSni", settings.masqueSni)
            put("warpDnsPreset", settings.warpDnsPreset)
            put("hybridWarpFallback", settings.hybridWarpFallback)
            put("hybridWarpSplit", settings.hybridWarpSplit)
            put("hybridYoutubeWarp", settings.hybridYoutubeWarp)
            put("hybridSplitDomains", settings.hybridSplitDomains)
            put("hybridBypassDomains", settings.hybridBypassDomains)
            put("masqueSmartDns", settings.masqueSmartDns)
            put("masqueDnsCategories", settings.masqueDnsCategories)
            put("masqueSmartDomains", settings.masqueSmartDomains)
            put("smartDnsProvider", settings.smartDnsProvider)
            put("smartDnsCustomUrl", settings.smartDnsCustomUrl)
            put("engineRaceGroups", settings.engineRaceGroups)
            put("engineHrr", settings.engineHrr)
            put("engineDnsNoFallback", settings.engineDnsNoFallback)
            put("engineAiDnsIp", settings.engineAiDnsIp)
            put("engineGameDnsIp", settings.engineGameDnsIp)
            put("engineYoutubeProxyIp", settings.engineYoutubeProxyIp)
            put("engineDomainRules", settings.engineDomainRules)
            put("modeAutoResult", settings.modeAutoResult)
            put("modeAutoReason", settings.modeAutoReason)
            put("tgProxyEnabled", settings.tgProxyEnabled)
            put("tgProxyPort", settings.tgProxyPort)
            put("tgProxySecret", settings.tgProxySecret)
            put("tgProxyCf", settings.tgProxyCf)
            put("tgProxyPort80", settings.tgProxyPort80)
            put("tgProxyWorkers", settings.tgProxyWorkers)
            put("tgProxyCfDomain", settings.tgProxyCfDomain)
            put("tgProxyTls", settings.tgProxyTls)
            put("tgProxySplit", settings.tgProxySplit)
            put("tgProxyPadding", settings.tgProxyPadding)
            put("tgProxySplitAll", settings.tgProxySplitAll)
            put("tgProxyFingerprint", settings.tgProxyFingerprint)
            put("tgProxyFlowseal", settings.tgProxyFlowseal)
            put("tgProxyTcpNoDelay", settings.tgProxyTcpNoDelay)
            put("tgProxyMediaGateway", settings.tgProxyMediaGateway)
            put("tgProxySafeMedia", settings.tgProxySafeMedia)
            put("tgProxyCdnStripe", settings.tgProxyCdnStripe)
            put("tgProxyPowerSave", settings.tgProxyPowerSave)
            put("tgProxyBufferKb", settings.tgProxyBufferKb)
            put("tgProxyHttp80", settings.tgProxyHttp80)
            put("tgProxyLan", settings.tgProxyLan)
            put("tgProxyPoolSize", settings.tgProxyPoolSize)
            put("tgProxyStandby", settings.tgProxyStandby)
            put("tgProxyVerbose", settings.tgProxyVerbose)
            put("tgProxyAutoStart", settings.tgProxyAutoStart)
            put("tgProxyAutoStop", settings.tgProxyAutoStop)
            put("tgProxySyncVpn", settings.tgProxySyncVpn)
            put("tgProxyDohMode", settings.tgProxyDohMode)
            put("tgProxyDohUrl", settings.tgProxyDohUrl)
            put("tgProxyTcpMss", settings.tgProxyTcpMss)
            put("tgProxySplitMode", settings.tgProxySplitMode)
            put("tgProxySplitDelayMs", settings.tgProxySplitDelayMs)
            put("tgProxyRecordFragment", settings.tgProxyRecordFragment)
            put("tgProxySocksOptimistic", settings.tgProxySocksOptimistic)
            put("tgProxyUplinkMode", settings.tgProxyUplinkMode)
            put("tgProxySocksUser", settings.tgProxySocksUser)
            put("tgProxySocksPass", settings.tgProxySocksPass)
            put("tgProxyBatteryQos", settings.tgProxyBatteryQos)
            put("tgProxyZombieAgeSec", settings.tgProxyZombieAgeSec)
            put("tgProxyKeepAliveSec", settings.tgProxyKeepAliveSec)
            put("tgProxyIpFamily", settings.tgProxyIpFamily)
            put("tgProxyHappyEyeballsMs", settings.tgProxyHappyEyeballsMs)
            put("tgProxyMode", settings.tgProxyMode)
            put("tgRemoteSourceUrl", settings.tgRemoteSourceUrl)
            put("tgRemoteAutoRefresh", settings.tgRemoteAutoRefresh)
            put("tgRemoteExtraSources", settings.tgRemoteExtraSources)
            put("tgRemoteIntervalMin", settings.tgRemoteIntervalMin)
            put("tgRemoteTimeoutSec", settings.tgRemoteTimeoutSec)
            put("tgRemoteConcurrency", settings.tgRemoteConcurrency)
            put("tgRemoteAutoCheck", settings.tgRemoteAutoCheck)
            put("tgRemoteHideDead", settings.tgRemoteHideDead)
            put("routing", settings.routing.toJson())
            put("dnsHttpProxyEnabled", settings.dnsHttpProxyEnabled)
            put("dnsHttpProxyPort", settings.dnsHttpProxyPort)
        })
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
        put("managedHosts", JSONArray().apply { managedHosts.forEach { put(it.toJson()) } })
        put("bridgeSets", JSONArray().apply { bridgeSets.forEach { put(it.toJson()) } })
        put("autoBridges", autoBridges.toJson())
        put("autoDns", autoDns.toJson())
        put("tgRemote", tgRemote.toJson())
        put("subscriptions", JSONArray().apply { subscriptions.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): AppConfig {
            val s = o.optJSONObject("settings") ?: JSONObject()
            val oldVersion = o.optInt("version", 1)
            val storedPalette = s.optString("palette", if (oldVersion < 2) "mono" else "indigo")
            val palette = if (oldVersion < 5 && storedPalette == "mono") "indigo" else storedPalette

            var profiles = o.optJSONArray("profiles")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Profile.fromJson(it) } }
            } ?: emptyList()
            val sets = o.optJSONArray("bridgeSets")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { BridgeSet.fromJson(it) } }
            }?.toMutableList() ?: mutableListOf()

            profiles = profiles.map { p ->
                if (p.torBridges.isBlank() || p.torBridgeSetId.isNotBlank()) return@map p
                val existing = sets.firstOrNull { it.profileId == p.id && it.source == "profile" }
                val set = existing ?: BridgeSet(
                    name = UiText.get(R.string.ui_mosty) + p.name.ifBlank { p.server.host },
                    bridges = splitBridges(p.torBridges),
                    source = "profile",
                    profileId = p.id,
                ).also { sets += it }
                p.copy(torBridgeSetId = set.id)
            }

            var customSetId = s.optString("torCustomBridgeSetId")
            val legacyBridges = s.optString("torBridges")
            if (customSetId.isBlank() && legacyBridges.isNotBlank()) {
                val set = sets.firstOrNull { it.source == "legacy" } ?: BridgeSet(
                    name = UiText.get(R.string.ui_moi_mosty),
                    bridges = splitBridges(legacyBridges),
                    source = "legacy",
                ).also { sets += it }
                customSetId = set.id
            }

            val auto = o.optJSONObject("autoBridges")?.let { AutoBridgeCache.fromJson(it) } ?: AutoBridgeCache()
            val autoDns = o.optJSONObject("autoDns")?.let { DnsAutoCache.fromJson(it) } ?: DnsAutoCache()
            val tgRemote = o.optJSONObject("tgRemote")?.let { TgRemoteCache.fromJson(it) } ?: TgRemoteCache()
            val subscriptions = o.optJSONArray("subscriptions")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { DnsSubscription.fromJson(it) } }
            }.orEmpty()

            val migratedProfiles = if (oldVersion < 4) migrateBridgeProfiles(profiles, sets) else profiles

            val routing = s.optJSONObject("routing")?.let { SplitTunnel.fromJson(it) }
                ?: (migratedProfiles.firstOrNull { it.id == o.optString("activeId") }
                    ?: migratedProfiles.firstOrNull { it.split.mode != "off" })
                    ?.split?.takeIf { it.mode != "off" }
                ?: SplitTunnel()

            return AppConfig(
                version = 10,
                activeId = o.optString("activeId"),
                settings = AppSettings(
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
                ),
                profiles = migratedProfiles,
                managedHosts = o.optJSONArray("managedHosts")?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { ManagedHost.fromJson(it) } }
                } ?: emptyList(),
                bridgeSets = sets,
                autoBridges = auto,
                autoDns = autoDns,
                tgRemote = tgRemote,
                subscriptions = subscriptions,
            )
        }

        private fun splitBridges(text: String): List<String> =
            text.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }

        private fun migrateBridgeProfiles(profiles: List<Profile>, sets: List<BridgeSet>): List<Profile> {
            if (sets.isEmpty()) return profiles
            val out = profiles.toMutableList()
            val seen = profiles.map { it.torBridgeGroup.trim() to it.torBridges.trim() }.toMutableSet()
            for (set in sets) {
                if (set.source == "profile" || set.bridges.isEmpty()) continue
                val group = set.name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) }
                for (raw in set.bridges) {
                    val line = raw.trim()
                    if (line.isBlank() || !seen.add(group to line)) continue
                    out += Profile(
                        name = "$group · ${bridgeLabel(line)}",
                        carrier = "tor",
                        provider = "",
                        authMode = "",
                        mode = "raw",
                        torTransport = "custom",
                        torBridges = line,
                        torBridgeGroup = group,
                    )
                }
            }
            return out
        }
    }
}

fun Profile.isBridgeProfile(): Boolean = carrier == "tor" || torBridgeGroup.isNotBlank()

fun Profile.isTunnelProfile(): Boolean = !isBridgeProfile()


fun bridgeLabel(line: String): String {
    val parts = line.trim().split(Regex("\\s+"))
    if (parts.isEmpty() || parts[0].isBlank()) return ""
    val addr = parts.getOrNull(1).orEmpty()
    return if (addr.isBlank()) parts[0] else "${parts[0]} · $addr"
}
