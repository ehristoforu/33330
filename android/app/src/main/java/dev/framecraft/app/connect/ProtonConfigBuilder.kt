package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

enum class ProtonProtocol(val key: String, val label: String) {
    AWG31("awg31", "AWG 3.1"),
    AWG30("awg30", "AWG 3.0"),
    AWG20("awg20", "AWG 2.0"),
    AWG15("awg15", "AWG 1.5"),
    WG("wg", "WireGuard"),
}

data class ProtonTimings(
    val contentPaddingAddition: String = "",
    val maxHandshakeAttempts: String = "",
    val keepaliveTimeout: String = "",
    val rejectAfterTime: String = "",
    val rekeyAfterTime: String = "",
    val rekeyTimeout: String = "",
)

object ProtonConfigBuilder {
    const val ADDRESS_V4 = "10.2.0.2"
    const val ADDRESS_V6 = "2a07:b944::2:2"
    const val DNS_V4 = "10.2.0.1"
    const val DNS_V6 = "2a07:b944::2:1"
    const val DEFAULT_MTU = 1420
    const val DEFAULT_PORT = 51820
    val ports = listOf(443, 4500, 500, 1224, 88, 5060, 51820, 80, 1194, 4569, 123)
    val fallbackPorts = listOf(443, 4500, 500, 1224, 88, 5060, 51820)
    private val publicDnsV4 = listOf("1.1.1.1", "1.0.0.1")
    private val publicDnsV6 = listOf("2606:4700:4700::1111", "2606:4700:4700::1001")

    private val autoOrder = listOf(
        ProtonProtocol.AWG20,
        ProtonProtocol.AWG30,
        ProtonProtocol.AWG31,
        ProtonProtocol.AWG15,
        ProtonProtocol.WG,
    )

    fun protocols(setting: String): List<ProtonProtocol> {
        val key = BaseModeCatalog.normalizeProtonProtocol(setting)
        if (key == "auto") return autoOrder
        return ProtonProtocol.entries.filter { it.key == key }.ifEmpty { autoOrder }
    }

    fun addressV6(settings: AppSettings): String =
        if (settings.protonIpv6 && !settings.warpIpv4Only) ADDRESS_V6 else ""

    fun dnsServers(settings: AppSettings): List<String> {
        val custom = DnsCatalog.optionalServersFor(settings.warpDnsPreset)
        if (custom.isNotEmpty()) return custom
        return if (addressV6(settings).isNotEmpty()) publicDnsV4 + publicDnsV6 else publicDnsV4
    }

    fun mtu(settings: AppSettings): Int = settings.protonMtu.coerceIn(576, 1500)

    fun effectivePort(settings: AppSettings): Int =
        settings.protonPort.takeIf { it in 1..65535 } ?: DEFAULT_PORT

    fun attemptPorts(settings: AppSettings): List<Int> {
        val selected = effectivePort(settings)
        return listOf(selected) + fallbackPorts.filter { it != selected }
    }

    fun build(
        server: ProtonServer,
        key: ProtonClientKey,
        settings: AppSettings,
        protocol: ProtonProtocol,
        random: Random = Random.Default,
        portOverride: Int? = null,
    ): JSONObject {
        val port = portOverride?.takeIf { it in 1..65535 } ?: effectivePort(settings)
        val endpoint = "${hostFor(server.entryIp)}:$port"
        val awg = awgFor(settings, protocol, random)
        return JSONObject()
            .put("endpoint", endpoint)
            .put("privateKey", key.privateKeyBase64)
            .put("peerPublicKey", server.publicKey)
            .put("presharedKey", "")
            .put("reserved", JSONArray())
            .put("addressV4", ADDRESS_V4)
            .put("addressV6", addressV6(settings))
            .put("mtu", mtu(settings))
            .put("keepalive", if (settings.protonKeepalive) 25 else -1)
            .put("awgStealth", false)
            .put("awg", DirectModeConfigBuilder.awgJson(awg))
    }

    internal fun timings(random: Random): ProtonTimings = ProtonTimings(
        contentPaddingAddition = randomRange(random, 5, 49, 50, 110),
        maxHandshakeAttempts = randomRange(random, 5, 24, 25, 40),
        keepaliveTimeout = randomRange(random, 5, 10, 11, 25),
        rejectAfterTime = randomRange(random, 50, 99, 100, 200),
        rekeyAfterTime = randomRange(random, 50, 99, 100, 150),
        rekeyTimeout = randomRange(random, 3, 9, 10, 15),
    )

    private fun awgFor(settings: AppSettings, protocol: ProtonProtocol, random: Random): AwgParams {
        val junk = if (protocol == ProtonProtocol.WG) AwgJunk(0, 0, 0) else junkFor(settings)
        val i1 = initialPacket(settings)
        val timed = protocol == ProtonProtocol.AWG30 || protocol == ProtonProtocol.AWG31
        val tp = if (timed) timings(random) else ProtonTimings()
        val advanced = protocol == ProtonProtocol.AWG31
        return AwgParams(
            jc = junk.jc,
            jmin = junk.jmin,
            jmax = junk.jmax,
            s1 = 0,
            s2 = 0,
            s3 = 0,
            s4 = 0,
            h1 = 1,
            h2 = 2,
            h3 = 3,
            h4 = 4,
            i1 = i1,
            contentPaddingAddition = tp.contentPaddingAddition,
            maxHandshakeAttempts = tp.maxHandshakeAttempts,
            keepaliveTimeout = tp.keepaliveTimeout,
            rejectAfterTime = tp.rejectAfterTime,
            rekeyAfterTime = tp.rekeyAfterTime,
            rekeyTimeout = tp.rekeyTimeout,
            randomTrailers = advanced && settings.protonRandomTrailers,
            disableCookies = advanced && settings.protonDisableCookies,
        )
    }

    private fun junkFor(settings: AppSettings): AwgJunk {
        return when (settings.protonJunkPreset) {
            "boost" -> AwgJunk(30, 10, 30)
            "off" -> AwgJunk(0, 0, 0)
            "custom" -> {
                val jc = settings.protonJc.coerceIn(0, 128)
                val jmin = settings.protonJmin.coerceIn(0, 1280)
                val jmax = settings.protonJmax.coerceIn(jmin, 1280)
                if (jc == 0 || jmin == 0 || jmax == 0) AwgJunk(0, 0, 0) else AwgJunk(jc, jmin, jmax)
            }
            else -> AwgJunk(3, 1, 3)
        }
    }

    private fun initialPacket(settings: AppSettings): String {
        settings.protonI1Packet.trim().takeIf { it.startsWith("<b ") && it.endsWith(">") && it.length <= 4096 }?.let { return it }
        settings.protonI1Domain.trim().takeIf { it.isNotEmpty() }?.let { domain ->
            ProtonI1.fromDomain(domain)?.let { return it }
        }
        return ProtonI1.defaultPacket()
    }

    private fun hostFor(raw: String): String {
        val host = raw.trim()
        return if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
    }

    private fun randomRange(random: Random, minLow: Int, minHigh: Int, maxLow: Int, maxHigh: Int): String {
        val lo = minLow + random.nextInt(minHigh - minLow + 1)
        val hi = maxLow + random.nextInt(maxHigh - maxLow + 1)
        return "$lo-$hi"
    }
}
