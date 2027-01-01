package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONObject

data class DesyncGroupStat(
    val id: Int,
    val calls: Int,
    val fails: Int,
    val pri: Int,
    val comment: String,
)

data class DesyncStats(
    val running: Boolean,
    val version: String,
    val totalTcp: Long,
    val totalUdp: Long,
    val hostCacheCount: Long,
    val hostCacheHits: Long,
    val autoTtlHits: Long,
    val activeTcp: Long = 0L,
    val dohQueries: Long = 0L,
    val dohFails: Long = 0L,
    val dnsFallback: Long = 0L,
    val dnsFails: Long = 0L,
    val dnsSuppressed: Long = 0L,
    val dnsFiltered: Long = 0L,
    val youtubeDns: Long = 0L,
    val smartSynths: Long = 0L,
    val aiProxyDead: Long = 0L,
    val diverseDns: Long = 0L,
    val fullTunnelDnsCache: Long = 0L,
    val observedGgc: Long = 0L,
    val quicDropped: Long = 0L,
    val cascadeFails: Long = 0L,
    val throttled16Kb: Long = 0L,
    val zeroEof: Long = 0L,
    val groups: List<DesyncGroupStat>,
)

data class BaseDiagnosticReport(
    val ok: Boolean,
    val lines: List<String>,
    val download: BaseDownloadResult? = null,
    val pq: BasePqTlsResult? = null,
    val stats: DesyncStats? = null,
) {
    fun text(): String = lines.joinToString("\n")
}

object BaseDiagnostics {
    fun parseStats(json: String): DesyncStats? {
        if (json.isBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val groupsArray = root.optJSONArray("groups")
        val groups = ArrayList<DesyncGroupStat>()
        if (groupsArray != null) {
            for (i in 0 until groupsArray.length()) {
                val o = groupsArray.optJSONObject(i) ?: continue
                groups += DesyncGroupStat(
                    id = o.optInt("id"),
                    calls = o.optInt("calls"),
                    fails = o.optInt("fails"),
                    pri = o.optInt("pri"),
                    comment = o.optString("comment"),
                )
            }
        }
        return DesyncStats(
            running = root.optBoolean("running", false),
            version = root.optString("version"),
            totalTcp = root.optLong("totalTcp"),
            totalUdp = root.optLong("totalUdp"),
            hostCacheCount = root.optLong("hostCacheCount"),
            hostCacheHits = root.optLong("hostCacheHits"),
            autoTtlHits = root.optLong("autoTtlHits"),
            activeTcp = root.optLong("activeTcp"),
            dohQueries = root.optLong("dohQueries"),
            dohFails = root.optLong("dohFails"),
            dnsFallback = root.optLong("dnsFallback"),
            dnsFails = root.optLong("dnsFails"),
            dnsSuppressed = root.optLong("dnsSuppressed"),
            dnsFiltered = root.optLong("dnsFiltered"),
            youtubeDns = root.optLong("youtubeDns"),
            smartSynths = root.optLong("smartSynths"),
            aiProxyDead = root.optLong("aiProxyDead"),
            diverseDns = root.optLong("diverseDns"),
            fullTunnelDnsCache = root.optLong("fullTunnelDnsCache"),
            observedGgc = root.optLong("observedGgc"),
            quicDropped = root.optLong("quicDropped"),
            cascadeFails = root.optLong("cascadeFails"),
            throttled16Kb = root.optLong("throttled16Kb"),
            zeroEof = root.optLong("zeroEof"),
            groups = groups,
        )
    }

    fun formatStats(stats: DesyncStats?): String {
        if (stats == null) return UiText.get(R.string.ui_net_statistiki)
        val top = stats.groups.maxByOrNull { it.calls }
        val topText = top?.let { UiText.get(R.string.ui_gruppa_vyz_osh, it.id, it.calls, it.fails) } ?: ""
        val extra = buildList {
            add(UiText.get(R.string.ui_aktivnyh_tcp, stats.activeTcp))
            add(UiText.get(R.string.ui_doh_osh, stats.dohQueries, stats.dohFails))
            add(UiText.get(R.string.ui_dns_rezerv, stats.dnsFallback))
            add("YouTube-DNS=${stats.youtubeDns}")
            add("Smart-DNS=${stats.smartSynths}")
            add("AI-dead=${stats.aiProxyDead}")
            add("Diverse-DNS=${stats.diverseDns}")
            add("GGC=${stats.observedGgc}")
            add("QUIC-drop=${stats.quicDropped}")
            add("16KB-stall=${stats.throttled16Kb}")
            add("zero-EOF=${stats.zeroEof}")
            add(UiText.get(R.string.ui_kaskad_sboi, stats.cascadeFails))
        }.joinToString(" · ")
        return "TCP=${stats.totalTcp} UDP=${stats.totalUdp} · host-cache ${stats.hostCacheHits}/${stats.hostCacheCount} · autoTTL ${stats.autoTtlHits} · $extra$topText"
    }

    fun errorLabel(kind: String): String = when {
        kind == "timeout" -> UiText.get(R.string.ui_taymaut)
        kind == "reset" -> UiText.get(R.string.ui_rst_sbros)
        kind == "tls" -> UiText.get(R.string.ui_tls_oshibka)
        kind == "eof" -> UiText.get(R.string.ui_pustoy_otvet)
        kind == "dns" -> "DNS"
        kind == "connect" -> UiText.get(R.string.ui_net_soedineniya)
        kind == "empty_host" -> UiText.get(R.string.ui_pustoy_host)
        kind == "socks_auth" || kind == "socks_proto" || kind.startsWith("socks") -> "SOCKS: $kind"
        kind == "start" -> UiText.get(R.string.ui_dvizhok_ne_zapustilsya)
        kind.startsWith("http_") -> "HTTP ${kind.removePrefix("http_")}"
        kind == "short_body" -> UiText.get(R.string.ui_malyy_otvet_24_kb)
        kind == "empty_body" -> UiText.get(R.string.ui_pustoe_telo)
        kind == "invalid_body" -> UiText.get(R.string.ui_nekorrektnyy_otvet)
        kind == "captcha_or_consent" -> UiText.get(R.string.ui_kapcha_soglasie)
        kind == "not_youtube_html" -> UiText.get(R.string.ui_ne_youtube_html)
        kind == "not_discord_html" -> UiText.get(R.string.ui_ne_discord_html)
        kind == "not_tls" -> UiText.get(R.string.ui_ne_tls_otvet)
        kind == "empty_tls" -> UiText.get(R.string.ui_pustoy_tls_otvet)
        kind.isBlank() -> "OK"
        else -> kind
    }

    fun run(
        context: Context,
        strategy: BaseStrategy?,
        host: String = "www.youtube.com",
        timeoutMs: Int = 4500,
    ): BaseDiagnosticReport {
        val wasRunning = BaseEngine.isRunning()
        var launched = wasRunning
        var startError = ""
        if (!wasRunning) {
            if (strategy == null) {
                startError = UiText.get(R.string.ui_net_strategii)
            } else if (!BaseEngine.available(context)) {
                startError = UiText.get(R.string.ui_dvizhok_base_ne_zagruzhen)
            } else if (BaseEngine.start(context, strategy, strategy.sni.ifBlank { host }) != 0) {
                startError = UiText.get(R.string.ui_baseengine_start_vernul_oshibku)
            } else if (!BaseEngine.waitSocks(2500)) {
                startError = UiText.get(R.string.ui_socks_127_0_0_1_ne_otvetil, BaseEngine.PORT)
                BaseEngine.stop()
            } else {
                launched = true
            }
        }
        val download = if (launched) {
            BaseProbe.download(host = host, timeoutMs = timeoutMs)
        } else {
            null
        }
        val pq = if (launched) {
            BaseProbe.pqTls(host = host, timeoutMs = timeoutMs)
        } else {
            null
        }
        val stats = if (launched) parseStats(BaseEngine.statsJson()) else null
        if (launched && !wasRunning) BaseEngine.stop()
        val lines = ArrayList<String>()
        lines += UiText.get(R.string.ui_dvizhok_base, if (BaseEngine.available(context)) UiText.get(R.string.ui_zagruzhen_b96bce) else UiText.get(R.string.ui_ne_zagruzhen))
        lines += UiText.get(R.string.ui_strategiya_731f90, strategy?.label ?: UiText.get(R.string.ui_ne_vybrana_21bec3))
        lines += "SOCKS 127.0.0.1:${BaseEngine.PORT}: ${if (wasRunning) UiText.get(R.string.ui_uzhe_zapuschen) else if (launched) UiText.get(R.string.ui_podnyalsya) else UiText.get(R.string.ui_ne_podnyalsya)}"
        if (startError.isNotBlank()) lines += UiText.get(R.string.ui_start, startError)
        if (download != null) {
            lines += if (download.ok) {
                UiText.get(R.string.ui_zagruzka_24_kb_ok_b_http, download.bytes, download.code)
            } else {
                UiText.get(R.string.ui_zagruzka_24_kb_fail_b, errorLabel(download.errorKind), download.bytes)
            }
        }
        if (pq != null) {
            lines += if (pq.ok) {
                UiText.get(R.string.ui_pq_tls_1_8_kb_ok_b, pq.responseBytes)
            } else {
                UiText.get(R.string.ui_pq_tls_1_8_kb_fail, errorLabel(pq.errorKind))
            }
        }
        if (stats != null) lines += UiText.get(R.string.ui_dvizhok_5a3e6c, formatStats(stats))
        val ok = launched && download?.ok == true && pq?.ok == true
        return BaseDiagnosticReport(ok, lines, download, pq, stats)
    }
}
