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
    val ports = listOf(51820, 443, 80, 500, 1194, 4500, 4569, 5060, 123, 88, 1224)

    fun protocols(setting: String): List<ProtonProtocol> {
        val key = BaseModeCatalog.normalizeProtonProtocol(setting)
        if (key == "auto") return ProtonProtocol.entries.toList()
        return ProtonProtocol.entries.filter { it.key == key }.ifEmpty { ProtonProtocol.entries.toList() }
    }

    fun build(
        server: ProtonServer,
        key: ProtonClientKey,
        settings: AppSettings,
        protocol: ProtonProtocol,
        random: Random = Random.Default,
    ): JSONObject {
        val host = hostFor(server.entryIp)
        val endpoints = ports.map { "$host:$it" }
        val awg = awgFor(settings, protocol, random)
        return JSONObject()
            .put("endpoint", endpoints.first())
            .put("endpoints", JSONArray(endpoints))
            .put("privateKey", key.privateKeyBase64)
            .put("peerPublicKey", server.publicKey)
            .put("presharedKey", "")
            .put("reserved", JSONArray())
            .put("addressV4", "10.2.0.2")
            .put("addressV6", "")
            .put("mtu", 1280)
            .put("keepalive", 25)
            .put("awgStealth", protocol == ProtonProtocol.WG)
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
        val junk = if (settings.awgJunkPreset == "off") AwgJunk(0, 0, 0) else BaseModeCatalog.junkFor(settings.awgJunkPreset)
        val i1 = if (protocol == ProtonProtocol.AWG15) "" else initialPacket(settings, protocol)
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
            randomTrailers = advanced,
            disableCookies = advanced,
        )
    }

    private fun initialPacket(settings: AppSettings, protocol: ProtonProtocol): String {
        val key = when (settings.awgI1Preset) {
            "auto" -> "compact"
            "off" -> if (protocol == ProtonProtocol.AWG31) "compact" else "off"
            else -> settings.awgI1Preset
        }
        return BaseModeCatalog.i1For(key)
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
