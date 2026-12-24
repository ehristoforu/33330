package dev.framecraft.app.base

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
        if (stats == null) return "статистика недоступна"
        val top = stats.groups.maxByOrNull { it.calls }
        val topText = top?.let { " · группа #${it.id}: ${it.calls} выз., ${it.fails} ош." } ?: ""
        val extra = buildList {
            add("активных TCP=${stats.activeTcp}")
            add("DoH=${stats.dohQueries}/${stats.dohFails} ош.")
            add("DNS-резерв=${stats.dnsFallback}")
            add("YouTube-DNS=${stats.youtubeDns}")
            add("Smart-DNS=${stats.smartSynths}")
            add("AI-dead=${stats.aiProxyDead}")
            add("Diverse-DNS=${stats.diverseDns}")
            add("GGC=${stats.observedGgc}")
            add("QUIC-drop=${stats.quicDropped}")
            add("16KB-stall=${stats.throttled16Kb}")
            add("zero-EOF=${stats.zeroEof}")
            add("каскад-сбои=${stats.cascadeFails}")
        }.joinToString(" · ")
        return "TCP=${stats.totalTcp} UDP=${stats.totalUdp} · host-cache ${stats.hostCacheHits}/${stats.hostCacheCount} · autoTTL ${stats.autoTtlHits} · $extra$topText"
    }

    fun errorLabel(kind: String): String = when {
        kind == "timeout" -> "таймаут"
        kind == "reset" -> "RST/сброс"
        kind == "tls" -> "TLS-ошибка"
        kind == "eof" -> "пустой ответ"
        kind == "dns" -> "DNS"
        kind == "connect" -> "нет соединения"
        kind == "empty_host" -> "пустой хост"
        kind == "socks_auth" || kind == "socks_proto" || kind.startsWith("socks") -> "SOCKS: $kind"
        kind == "start" -> "движок не запустился"
        kind.startsWith("http_") -> "HTTP ${kind.removePrefix("http_")}"
        kind == "short_body" -> "малый ответ (<24 КБ)"
        kind == "empty_body" -> "пустое тело"
        kind == "invalid_body" -> "некорректный ответ"
        kind == "captcha_or_consent" -> "капча/согласие"
        kind == "not_youtube_html" -> "не YouTube HTML"
        kind == "not_discord_html" -> "не Discord HTML"
        kind == "not_tls" -> "не TLS-ответ"
        kind == "empty_tls" -> "пустой TLS-ответ"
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
                startError = "нет стратегии"
            } else if (!BaseEngine.available(context)) {
                startError = "движок Base не загружен"
            } else if (BaseEngine.start(context, strategy, strategy.sni.ifBlank { host }) != 0) {
                startError = "BaseEngine.start вернул ошибку"
            } else if (!BaseEngine.waitSocks(2500)) {
                startError = "SOCKS 127.0.0.1:${BaseEngine.PORT} не ответил"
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
        lines += "движок Base: ${if (BaseEngine.available(context)) "загружен" else "недоступен"}"
        lines += "стратегия: ${strategy?.label ?: "не выбрана"}"
        lines += "SOCKS 127.0.0.1:${BaseEngine.PORT}: ${if (wasRunning) "уже запущен" else if (launched) "поднялся" else "не поднялся"}"
        if (startError.isNotBlank()) lines += "старт: $startError"
        if (download != null) {
            lines += if (download.ok) {
                "загрузка 24 КБ: OK · ${download.bytes} Б · HTTP ${download.code}"
            } else {
                "загрузка 24 КБ: FAIL · ${errorLabel(download.errorKind)} · ${download.bytes} Б"
            }
        }
        if (pq != null) {
            lines += if (pq.ok) {
                "PQ-TLS 1.8 КБ: OK · ${pq.responseBytes} Б"
            } else {
                "PQ-TLS 1.8 КБ: FAIL · ${errorLabel(pq.errorKind)}"
            }
        }
        if (stats != null) lines += "движок: ${formatStats(stats)}"
        val ok = launched && download?.ok == true && pq?.ok == true
        return BaseDiagnosticReport(ok, lines, download, pq, stats)
    }
}
