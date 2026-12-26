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
    val ports = listOf(51820, 443, 80, 500, 1194, 4500, 4569, 5060, 123, 88, 1224)

    fun protocols(setting: String): List<ProtonProtocol> {
        val key = BaseModeCatalog.normalizeProtonProtocol(setting)
        if (key == "auto") return ProtonProtocol.entries.toList()
        return ProtonProtocol.entries.filter { it.key == key }.ifEmpty { ProtonProtocol.entries.toList() }
    }

    fun addressV6(settings: AppSettings): String =
        if (settings.protonIpv6 && !settings.warpIpv4Only) ADDRESS_V6 else ""

    fun dnsServers(settings: AppSettings): List<String> =
        if (addressV6(settings).isNotEmpty()) listOf(DNS_V4, DNS_V6) else listOf(DNS_V4)

    fun mtu(settings: AppSettings): Int = settings.protonMtu.coerceIn(576, 1500)

    fun effectivePort(settings: AppSettings): Int =
        settings.protonPort.takeIf { it in 1..65535 } ?: DEFAULT_PORT

    fun build(
        server: ProtonServer,
        key: ProtonClientKey,
        settings: AppSettings,
        protocol: ProtonProtocol,
        random: Random = Random.Default,
    ): JSONObject {
        val host = hostFor(server.entryIp)
        val selected = effectivePort(settings)
        val orderedPorts = listOf(selected) + ports.filter { it != selected }
        val endpoints = orderedPorts.map { "$host:$it" }
        val awg = awgFor(settings, protocol, random)
        return JSONObject()
            .put("endpoint", endpoints.first())
            .put("endpoints", JSONArray(endpoints))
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
        if (protocol == ProtonProtocol.WG) {
            return AwgParams(h1 = 1, h2 = 2, h3 = 3, h4 = 4)
        }
        val junk = junkFor(settings)
        val i1 = initialPacket(settings, protocol)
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
        if (settings.awgJunkPreset == "off") return AwgJunk(0, 0, 0)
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

    private fun initialPacket(settings: AppSettings, protocol: ProtonProtocol): String {
        if (protocol == ProtonProtocol.AWG15) return ""
        settings.protonI1Packet.trim().takeIf { it.startsWith("<b ") && it.endsWith(">") && it.length <= 4096 }?.let { return it }
        settings.protonI1Domain.trim().takeIf { it.isNotEmpty() }?.let { domain ->
            ProtonI1.fromDomain(domain)?.let { return it }
        }
        return when (settings.awgI1Preset) {
            "auto" -> ProtonI1.defaultPacket()
            "off" -> if (protocol == ProtonProtocol.AWG31) ProtonI1.defaultPacket() else ""
            "compact", "full", "dynamic", "dual-dns", "dual-quic" -> BaseModeCatalog.i1For(settings.awgI1Preset)
            else -> ProtonI1.defaultPacket()
        }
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
