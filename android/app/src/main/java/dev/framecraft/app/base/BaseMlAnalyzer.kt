package dev.framecraft.app.base

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

data class BaseNetworkFeatures(
    val wifi: Boolean = false,
    val mobile: Boolean = false,
    val ethernet: Boolean = false,
    val carrier: String = "",
    val networkType: String = "",
    val signalLevel: Int = -1,
    val signalDbm: Int = 0,
    val validated: Boolean = true,
    val captivePortal: Boolean = false,
    val metered: Boolean = true,
    val downstreamKbps: Int = 0,
    val upstreamKbps: Int = 0,
    val dnsMs: Long = -1L,
    val youtubeMs: Long = -1L,
    val googleMs: Long = -1L,
    val discordMs: Long = -1L,
    val udpAvailable: Boolean = true,
)

data class BaseMlFeedback(
    val template: String,
    val ok: Boolean,
    val pqOk: Boolean,
    val ms: Long,
)

object BaseMlAnalyzer {
    const val DYNAMIC_ID = "ml-dynamic"
    private val strictCarriers = listOf(
        "mts", "мтс", "beeline", "билайн", "megafon", "мегафон",
        "tele2", "теле2", "т2", "yota", "йота", "rostelecom", "ростелеком",
        "motiv", "мотив", "tinkoff", "тинькофф",
    )

    fun collect(context: Context, probeReachability: Boolean = true): BaseNetworkFeatures {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm?.activeNetwork
        val caps = if (cm != null && active != null) cm.getNetworkCapabilities(active) else null
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val mobile = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val ethernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val tm = context.getSystemService(TelephonyManager::class.java)
        val carrier = carrierFrom(tm)
        val netType = runCatching {
            if (mobile) networkTypeName(tm?.dataNetworkType ?: 0) else if (wifi) "wifi" else if (ethernet) "ethernet" else "other"
        }.getOrDefault("unknown")
        val signal = runCatching {
            if (mobile) {
                tm?.signalStrength?.level
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                caps?.signalStrength
            } else {
                null
            }
        }.getOrNull() ?: -1
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val captive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
        val metered = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val down = caps?.linkDownstreamBandwidthKbps ?: 0
        val up = caps?.linkUpstreamBandwidthKbps ?: 0
        var dnsMs = -1L
        var youtubeMs = -1L
        var googleMs = -1L
        var discordMs = -1L
        var udpOk = !mobile || signal >= 0
        if (probeReachability) {
            val hosts = listOf("www.google.com", "www.youtube.com", "discord.com")
            val timings = java.util.concurrent.ConcurrentHashMap<String, Long>()
            val threads = hosts.map { host ->
                Thread({ timings[host] = tcpProbe(host) }, "ml-probe").apply {
                    isDaemon = true
                    start()
                }
            }
            threads.forEach { runCatching { it.join(1200) } }
            googleMs = timings["www.google.com"] ?: -1L
            youtubeMs = timings["www.youtube.com"] ?: -1L
            discordMs = timings["discord.com"] ?: -1L
            dnsMs = googleMs
            udpOk = BaseProbe.udpDnsProbe(timeoutMs = 500)
        }
        return BaseNetworkFeatures(
            wifi = wifi,
            mobile = mobile,
            ethernet = ethernet,
            carrier = carrier,
            networkType = netType,
            signalLevel = signal,
            validated = validated,
            captivePortal = captive,
            metered = metered,
            downstreamKbps = down,
            upstreamKbps = up,
            dnsMs = dnsMs,
            youtubeMs = youtubeMs,
            googleMs = googleMs,
            discordMs = discordMs,
            udpAvailable = udpOk,
        )
    }

    fun analyze(
        features: BaseNetworkFeatures,
        feedback: List<BaseMlFeedback> = emptyList(),
    ): BaseStrategy {
        val scores = templateScores(features)
        val learned = feedback.groupBy { it.template }.mapValues { (_, list) ->
            val ok = list.count { it.ok }
            val pq = list.count { it.ok && it.pqOk }
            val avgMs = if (list.isEmpty()) 0L else list.map { it.ms }.average().toLong()
            ok * 12 + pq * 10 - (avgMs / 250).toInt()
        }
        val ranked = scores.map { (template, base) ->
            template to (base + (learned[template] ?: 0))
        }.sortedByDescending { it.second }
        val template = ranked.firstOrNull()?.first ?: "balanced"
        val sni = chooseSni(features)
        val args = argsFor(template, features, sni)
        val signals = signalsSummary(features)
        val description = "ML-анализ: $template · $signals · SNI $sni"
        return BaseStrategy(
            id = DYNAMIC_ID,
            name = "ML-динамика",
            description = description,
            tags = listOf(
                "ml", "dynamic", template, "tls", "universal",
                if (template == "balanced") "youtube" else "mobile",
                if (features.udpAvailable) "udp" else "quic",
                "template:$template", netTag(features),
            ),
            protocol = if (template == "light") "tls" else "any",
            sni = sni,
            weight = 100,
            args = args,
        )
    }

    fun templateScores(f: BaseNetworkFeatures): Map<String, Int> {
        val carrier = f.carrier.lowercase(Locale.ROOT)
        val strict = strictCarriers.any { carrier.contains(it) } || f.mobile
        val weak = f.signalLevel in 0..1 || (f.downstreamKbps in 1..1200) || (f.googleMs > 900 && f.googleMs > 0)
        val slowDns = f.dnsMs > 1500 && f.dnsMs > 0
        val googleOk = f.googleMs >= 0 || !f.validated
        val youtubeOk = f.youtubeMs >= 0 || !f.validated
        val base = linkedMapOf(
            "balanced" to 60,
            "mobile" to if (f.mobile || strict) 58 else 30,
            "aggressive" to if (strict) 56 else 40,
            "light" to if (weak || slowDns || !f.validated) 66 else 46,
        )
        if (f.captivePortal) return base.mapValues { (k, v) -> if (k == "light") v + 40 else v - 50 }
        if (f.wifi && f.signalLevel >= 2) {
            base["balanced"] = base.getValue("balanced") + 8
        }
        if (f.mobile) {
            base["mobile"] = base.getValue("mobile") + 12
            base["light"] = base.getValue("light") + 4
        }
        if (strict) {
            base["aggressive"] = base.getValue("aggressive") + 8
            base["mobile"] = base.getValue("mobile") + 10
        }
        if (f.downstreamKbps >= 5000) base["balanced"] = base.getValue("balanced") + 6
        if (youtubeOk && !googleOk) base["balanced"] = base.getValue("balanced") + 4
        if (!f.udpAvailable) base["aggressive"] = base.getValue("aggressive") + 4
        if (f.ethernet) base["balanced"] = base.getValue("balanced") + 10
        return base
    }

    fun chooseSni(f: BaseNetworkFeatures): String {
        val candidates = listOf(
            "www.youtube.com" to f.youtubeMs,
            "www.google.com" to f.googleMs,
            "discord.com" to f.discordMs,
        )
        if (!f.validated) return "www.google.com"
        val reachable = candidates.filter { it.second in 1..2500 }
        val best = reachable.minByOrNull { it.second } ?: candidates.first()
        return best.first
    }

    private fun argsFor(template: String, f: BaseNetworkFeatures, sni: String): List<String> {
        val tuning = if (f.mobile) listOf("-T2:16384", "-W1.2:2:16384") else listOf("-T1.5:16384", "-W0.8:2:16384")
        val quic = if (f.udpAvailable && f.mobile) {
            listOf(
                "-Kq", "--udp-ttl", "0", "--quic-rand", "-l", "{blob:quic_google2}", "-a4",
                "--quic-upgrade", "--udp-pad", "32:1200:300", "-An",
                "-Ku", "-V443", "--rst", "-An",
            )
        } else {
            listOf("-Kq", "--drop-quic", "-An", "-Ku", "-V443", "--rst", "-An")
        }
        val discord = listOf("-Kd", "--udp-ttl", "0", "-l", "{blob:active_discord}", "-a6", "-An")
        val http = listOf("-Kh", "-V80", "-Mh", "-s1+h", "-An")
        val tls = when (template) {
            "light" -> listOf(
                "-Kt", "-r1+sl", "-s0+sl", "-s-1+se", "-At,s",
                "-Kt", "-d1", "-s3+s", "-At,s",
                "-Kt", "-o1", "-r1+sl", "-d0+sl",
            )
            "mobile" -> listOf(
                "-Kt", "-r1+sl", "-s0+sd", "-s3+sd", "-s-1+se", "-At,s",
                "-Kt", "-d1", "-s3+s", "-At,s",
                "-Kt", "-n", sni, "-Qr,d", "-l", "{blob:tls_sochi_park}", "-f-1", "--autottl", "2:3-10",
                "-t5", "-d1", "-d0+sl", "--disorder-ttl", "2",
            )
            "aggressive" -> listOf(
                "-Kt", "-n", sni, "-Qr,d", "-l", "{blob:tls_google}", "--tls-pad", "1500", "-f-1",
                "--autottl", "2:3-12", "-t6", "-r1+sl", "-s0+sl", "-At,r,s,c", "-Ls",
                "-Kt", "-r1+sl", "-d1", "-d0+sl", "--disorder-ttl", "2", "-At,r,s,c", "-Ls",
                "-Kt", "-n", sni, "-Qr,d", "-l", "{blob:tls_max}", "-f-1", "-t8", "-r1+sl", "-At,r,s,c", "-Ls",
                "-Kt", "-o1", "-r-5+se",
            )
            else -> listOf(
                "-Kt", "-o1", "-s1+s", "-d3+s", "-r1+sl", "-At,s",
                "-Kt", "-r1+sl", "-d1", "-s3+s", "-At,s",
                "-Kt", "-n", sni, "-Qr,d", "-l", "{blob:tls_google}", "--tls-pad", "1500",
                "-r1+sl", "-f-1", "-t6", "-An",
            )
        }
        return tuning + quic + discord + http + tls
    }

    fun recordResult(context: Context, strategy: BaseStrategy, result: BaseProbeResult) {
        val template = templateOf(strategy) ?: return
        BaseMlFeedbackStore.record(context, template, result)
    }

    fun loadFeedback(context: Context): List<BaseMlFeedback> = BaseMlFeedbackStore.load(context)

    fun templateOf(strategy: BaseStrategy): String? =
        strategy.tags.firstOrNull { it.startsWith("template:") }?.removePrefix("template:")

    fun refresh(context: Context, probeReachability: Boolean = true): BaseStrategy {
        val features = collect(context, probeReachability)
        val strategy = analyze(features, loadFeedback(context))
        BaseStrategies.saveDynamic(context, strategy)
        return strategy
    }

    private fun signalsSummary(f: BaseNetworkFeatures): String = buildList {
        add(if (f.wifi) "Wi-Fi" else if (f.mobile) "mobile" else if (f.ethernet) "ethernet" else "network")
        if (f.networkType.isNotBlank()) add(f.networkType)
        if (f.carrier.isNotBlank()) add(f.carrier)
        if (f.signalLevel >= 0) add("signal=${f.signalLevel}")
        if (f.downstreamKbps > 0) add("${f.downstreamKbps}kbps")
        if (f.googleMs >= 0) add("google=${f.googleMs}ms")
        if (f.youtubeMs >= 0) add("youtube=${f.youtubeMs}ms")
        if (!f.validated) add("not-validated")
    }.joinToString(" · ")

    private fun netTag(f: BaseNetworkFeatures): String =
        if (f.wifi) "wifi" else if (f.mobile) "mobile" else "other"

    private fun carrierFrom(tm: TelephonyManager?): String {
        val raw = runCatching {
            listOfNotNull(tm?.networkOperatorName, tm?.simOperatorName)
                .firstOrNull { it.isNotBlank() }
        }.getOrNull().orEmpty()
        return raw.trim()
    }

    private fun networkTypeName(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_GSM -> "2G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "mobile"
        else -> "mobile-$type"
    }

    private fun tcpProbe(host: String, timeoutMs: Int = 700): Long {
        val t0 = System.currentTimeMillis()
        val addresses = BaseDnsCache.resolve(host)
        if (addresses.isEmpty()) return -1L
        for (address in addresses.take(2)) {
            val ok = runCatching {
                Socket().use {
                    it.tcpNoDelay = true
                    it.connect(InetSocketAddress(address, 443), timeoutMs)
                }
                true
            }.getOrDefault(false)
            if (ok) return (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        }
        return -1L
    }
}
