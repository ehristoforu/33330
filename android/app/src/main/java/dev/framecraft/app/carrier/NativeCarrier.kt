package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class CarrierKind(val protocol: String, val executable: String, val configFlag: String, val minimumApi: Int, val tcpOnly: Boolean = false) {
    OPENFLUX("openflux", "libopenflux.so", "--framecraft-config", 24),
    OPENFLUXKEY("openfluxkey", "libopenfluxkey.so", "--framecraft-config", 24),
    OLCRTC("olcrtc", "libolcrtc.so", "--framecraft-config", 24, tcpOnly = true),
    CSQTT("csqtt", "libqwdtt.so", "-csqtt-config", 26),
    MRTT("mrtt", "libmrtt.so", "-config", 26),
    QWDTT("qwdtt", "libqwdtt.so", "-config", 24),
    WDTTPLUS("wdttplus", "libwdttplus.so", "", 24),
    FREETURN("freeturn", "libfreeturn.so", "--framecraft-config", 24),
    FREETURN_TCP("freeturn-tcp", "libfreeturn.so", "--framecraft-config", 24, tcpOnly = true),
    DNSTT("dnstt", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    VAYDNS("vaydns", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    SLIPSTREAM("slipstream", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    MASTERDNS("masterdns", "libmasterdns.so", "--framecraft-config", 24, tcpOnly = true),
    COTTENDNS("cottendns", "libcottendns.so", "--framecraft-config", 24, tcpOnly = true),
    STORMNDS("stormdns", "libstormdns.so", "--framecraft-config", 24, tcpOnly = true),
    SOAR("soar", "libsoar.so", "--framecraft-config", 24, tcpOnly = true),
    S3BYPASS("s3bypass", "libs3bypass.so", "--framecraft-config", 24),
    AIVPN("aivpn", "libaivpn.so", "--framecraft-config", 24),
    SSTP("sstp", "libsstp.so", "--framecraft-config", 24),
    JOREY("jorey", "libjorey.so", "", 24, tcpOnly = true),
    TOTS("tots", "libtots.so", "", 24),
}

data class CarrierBridgeCredentials(val username: String, val password: String) {
    companion object {
        fun fresh() = CarrierBridgeCredentials(UUID.randomUUID().toString(), UUID.randomUUID().toString())
    }
}

object NativeCarrierRegistry {
    val nativeProtocols: Set<String> = setOf(
        "openflux", "openfluxkey", "olcrtc", "csqtt", "mrtt", "qwdtt", "wdttplus", "freeturn",
        "dnstt", "vaydns", "slipstream", "masterdns", "cottendns", "stormdns", "soar", "s3bypass", "aivpn", "sstp",
        "jorey", "tots",
    )

    fun kindFor(protocol: String, method: String = ""): CarrierKind? {
        val p = protocol.lowercase()
        return when (p) {
            "openflux" -> CarrierKind.OPENFLUX
            "openfluxkey" -> CarrierKind.OPENFLUXKEY
            "olcrtc" -> CarrierKind.OLCRTC
            "csqtt" -> CarrierKind.CSQTT
            "mrtt" -> CarrierKind.MRTT
            "qwdtt" -> CarrierKind.QWDTT
            "wdttplus", "wdtt-plus" -> CarrierKind.WDTTPLUS
            "freeturn" -> if (method == "tcp") CarrierKind.FREETURN_TCP else CarrierKind.FREETURN
            "dnstt" -> CarrierKind.DNSTT
            "vaydns" -> CarrierKind.VAYDNS
            "slipstream" -> CarrierKind.SLIPSTREAM
            "masterdns" -> CarrierKind.MASTERDNS
            "cottendns" -> CarrierKind.COTTENDNS
            "stormdns" -> CarrierKind.STORMNDS
            "soar" -> CarrierKind.SOAR
            "slipnet" -> CarrierKind.DNSTT
            "s3bypass", "s3-bypass" -> CarrierKind.S3BYPASS
            "aivpn" -> CarrierKind.AIVPN
            "sstp" -> CarrierKind.SSTP
            "jorey" -> CarrierKind.JOREY
            "tots" -> CarrierKind.TOTS
            else -> null
        }
    }

    fun isNativeProtocol(protocol: String): Boolean = kindFor(protocol) != null

    fun isDnsProtocol(protocol: String): Boolean = protocol.lowercase() in setOf(
        "dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet",
    )

    fun kindForProfile(profile: Profile): CarrierKind? {
        val protocol = profile.protocol.lowercase()
        if (protocol == "slipnet") {
            val type = runCatching { JSONObject(profile.carrierConfig).optString("type").lowercase() }.getOrDefault("")
            return when (type) {
                "vaydns" -> CarrierKind.VAYDNS
                "slipstream" -> CarrierKind.SLIPSTREAM
                else -> CarrierKind.DNSTT
            }
        }
        if (protocol == "wdttplus" || protocol == "wdtt-plus") {
            val cfg = NativeSchema.initialConfig(profile)
            if (cfg.optBoolean("legacy") && cfg.optString("engine", "qwdtt") == "qwdtt") return CarrierKind.QWDTT
            return CarrierKind.WDTTPLUS
        }
        return kindFor(profile.protocol, profile.method)
    }

    fun executable(context: android.content.Context, kind: CarrierKind): File? {
        val dir = File(context.applicationInfo.nativeLibraryDir)
        val file = File(dir, kind.executable)
        return file.takeIf { it.exists() && it.canExecute() }
    }

    fun buildConfig(
        profile: Profile,
        socksPort: Int,
        udpPort: Int,
        credentials: CarrierBridgeCredentials,
        dns: List<String> = listOf("1.1.1.1", "8.8.8.8"),
        deviceId: String = profile.id,
        systemDns: List<String> = dns,
        stateDir: String = "",
        privateDir: String = "",
        resolverPool: List<String> = emptyList(),
        scanOnly: Boolean = false,
        speedMode: String = "balanced",
    ): String {
        require(socksPort in 1..65535 && udpPort in 1..65535) { UiText.get(R.string.ui_nekorrektnyy_lokalnyy_port) }
        val kind = kindForProfile(profile) ?: error(UiText.get(R.string.ui_protokol_ne_podderzhivaetsya_native_carrier, profile.protocol))
        val o = when (kind) {
            CarrierKind.OPENFLUX -> openfluxConfig(profile)
            CarrierKind.OPENFLUXKEY -> openfluxKeyConfig(profile)
            CarrierKind.OLCRTC -> olcrtcConfig(profile, deviceId)
            CarrierKind.CSQTT -> csqttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.MRTT -> mrttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.QWDTT -> qwdttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.FREETURN, CarrierKind.FREETURN_TCP -> freeturnConfig(profile, udpPort, credentials, stateDir)
            CarrierKind.WDTTPLUS -> wdttPlusConfig(profile, socksPort, udpPort, deviceId, credentials, privateDir)
            CarrierKind.DNSTT, CarrierKind.VAYDNS, CarrierKind.SLIPSTREAM,
            CarrierKind.MASTERDNS, CarrierKind.COTTENDNS, CarrierKind.STORMNDS, CarrierKind.SOAR ->
                dnsTunnelConfig(profile, kind.protocol, dns, systemDns, resolverPool, scanOnly, speedMode)
            CarrierKind.S3BYPASS -> s3BypassConfig(profile)
            CarrierKind.AIVPN -> aivpnConfig(profile)
            CarrierKind.SSTP -> sstpConfig(profile)
            CarrierKind.JOREY -> joreyConfig(profile, socksPort, udpPort)
            CarrierKind.TOTS -> error(UiText.get(R.string.ui_tots_zapuskaetsya_cherez_sistemnyy_tun_servis))
        }
        if (kind != CarrierKind.WDTTPLUS && kind != CarrierKind.JOREY && kind != CarrierKind.TOTS) {
            o.put("socks", "127.0.0.1:$socksPort")
            o.put("socks_user", credentials.username)
            o.put("socks_pass", credentials.password)
        }
        return o.toString()
    }

    fun buildScanConfig(profile: Profile, resolvers: List<String>): String = buildConfig(
        profile = profile,
        socksPort = 1,
        udpPort = 1,
        credentials = CarrierBridgeCredentials("scan", "scan"),
        dns = resolvers,
        systemDns = emptyList(),
        resolverPool = emptyList(),
        scanOnly = true,
    )

    fun redact(line: String): String = line
        .replace(Regex("(access_token|vk_token|vk_access_token|max_token|password|pass|credential|secret|token|hashes|teams_key|socks_pass)=([^&\\s]+)", RegexOption.IGNORE_CASE), "$1=<…>")
        .replace(Regex("(Bearer\\s+)[A-Za-z0-9._-]+"), "$1<…>")

    fun isNoisyLog(line: String): Boolean {
        val l = line.lowercase()
        if (l.contains("error") || l.contains("fatal") || l.contains("fail") || l.contains("panic") || l.contains(UiText.get(R.string.ui_oshib))) return false
        return l.contains(UiText.get(R.string.ui_debag)) || l.contains("[debug]") || l.contains("[raw-diag") ||
            l.contains(UiText.get(R.string.ui_statistika_54ebee)) || l.contains("throttling:") || l.contains("waiting...")
    }
}
