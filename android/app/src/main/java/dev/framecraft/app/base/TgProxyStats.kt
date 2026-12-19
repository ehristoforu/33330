package dev.framecraft.app.base

import org.json.JSONArray
import org.json.JSONObject

data class TgStatsRaw(
    val bytesDownTotal: Long? = null,
    val bytesUpTotal: Long? = null,
    val active: Long? = null,
    val total: Long? = null,
    val rttMs: Double? = null,
    val successPct: Double? = null,
    val errors: Long? = null,
    val warmReady: Long? = null,
    val warmTarget: Long? = null,
    val domain: String = "",
)

data class TgStatsPoint(
    val tsMs: Long = 0L,
    val downBps: Double = 0.0,
    val upBps: Double = 0.0,
    val active: Long = 0L,
    val total: Long = 0L,
    val rttMs: Double? = null,
    val successPct: Double? = null,
    val errors: Long = 0L,
    val warmReady: Long? = null,
    val warmTarget: Long? = null,
)

object TgProxyStats {
    fun parse(json: String): TgStatsRaw? {
        val text = json.trim()
        if (text.isEmpty()) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val values = LinkedHashMap<String, Any>()
        collect(root, values, "")
        val down = firstNum(values, "bytes_down", "total_bytes_down")
            ?.toLong()
            ?: sumNum(values, "socks5_bytes_down", "mtproto_bytes_down")?.toLong()
        val up = firstNum(values, "bytes_up", "total_bytes_up")
            ?.toLong()
            ?: sumNum(values, "socks5_bytes_up", "mtproto_bytes_up")?.toLong()
        val active = firstNum(values, "connections_active", "active_conns")?.toLong()
            ?: sumNum(values, "socks5_connections_active", "mtproto_connections_active")?.toLong()
        val total = firstNum(values, "connections_total")?.toLong()
            ?: sumNum(values, "socks5_connections_total", "mtproto_connections_total")?.toLong()
        val rtt = firstNum(values, "balancer_median_rtt_ms", "smoothed_rtt_ms", "rtt_ms", "probe_rtt_ms")
            ?.takeIf { it > 0.0 }
        val success = firstNum(values, "success_rate_percent")
        val errors = sumNum(
            values,
            "ws_errors", "mtproto_errors", "socks5_errors", "balancer_failure_count", "tls_failures", "connections_bad",
        )?.toLong() ?: firstNum(values, "errors")?.toLong()
        val warmReady = firstNum(values, "warm_ready")?.toLong()
            ?: sumNum(values, "socks5_warm_ready", "mtproto_warm_ready")?.toLong()
        val warmTarget = firstNum(values, "warm_target")?.toLong()
            ?: sumNum(values, "socks5_warm_target", "mtproto_warm_target")?.toLong()
        val domain = firstStr(values, "balancer_active_domain", "active_domain", "domain")
        return TgStatsRaw(
            bytesDownTotal = down,
            bytesUpTotal = up,
            active = active,
            total = total,
            rttMs = rtt,
            successPct = success,
            errors = errors,
            warmReady = warmReady,
            warmTarget = warmTarget,
            domain = domain,
        )
    }

    fun sample(raw: TgStatsRaw, prev: TgStatsRaw?, prevTsMs: Long, nowMs: Long): TgStatsPoint {
        val dt = if (prevTsMs > 0L) ((nowMs - prevTsMs).coerceAtLeast(1L)) / 1000.0 else 1.0
        fun rate(current: Long?, previous: Long?): Double {
            if (current == null || previous == null || current < previous) return 0.0
            return (current - previous) / dt
        }
        return TgStatsPoint(
            tsMs = nowMs,
            downBps = rate(raw.bytesDownTotal, prev?.bytesDownTotal),
            upBps = rate(raw.bytesUpTotal, prev?.bytesUpTotal),
            active = raw.active ?: 0L,
            total = raw.total ?: 0L,
            rttMs = raw.rttMs,
            successPct = raw.successPct,
            errors = raw.errors ?: 0L,
            warmReady = raw.warmReady,
            warmTarget = raw.warmTarget,
        )
    }

    private fun collect(source: JSONObject, out: MutableMap<String, Any>, prefix: String) {
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val fullKey = if (prefix.isEmpty()) key else "${prefix}_$key"
            when (val value = source.opt(key)) {
                is JSONObject -> collect(value, out, fullKey)
                is Number -> if (fullKey !in out) out[fullKey] = value.toDouble()
                is String -> {
                    if (fullKey !in out) out[fullKey] = value
                    val number = value.trim().toDoubleOrNull()
                    if (number != null && "$fullKey#num" !in out) out["$fullKey#num"] = number
                }
                is JSONArray -> Unit
                else -> Unit
            }
        }
    }

    private fun firstNum(values: Map<String, Any>, vararg keys: String): Double? {
        for (key in keys) {
            val direct = toDouble(values[key])
            if (direct != null) return direct
            val parsed = values["$key#num"]
            if (parsed is Number) return parsed.toDouble()
        }
        return null
    }

    private fun sumNum(values: Map<String, Any>, vararg keys: String): Double? {
        var sum = 0.0
        var found = false
        for (key in keys) {
            val value = firstNum(values, key) ?: continue
            sum += value
            found = true
        }
        return if (found) sum else null
    }

    private fun firstStr(values: Map<String, Any>, vararg keys: String): String {
        for (key in keys) {
            val value = values[key] as? String
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    private fun toDouble(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        else -> null
    }
}
