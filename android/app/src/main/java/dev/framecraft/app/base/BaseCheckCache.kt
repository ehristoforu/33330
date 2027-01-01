package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BaseCheckRecord(
    val network: String,
    val id: String,
    val bytes: Long,
    val pqOk: Boolean,
    val ms: Long,
    val atMs: Long,
    val errorKind: String = "",
)

object BaseCheckCache {
    private const val FILE = "base_checks.json"
    private const val MAX_RECORDS = 8

    fun encode(records: List<BaseCheckRecord>): String {
        val array = JSONArray()
        records.forEach { r ->
            array.put(
                JSONObject().apply {
                    put("network", r.network)
                    put("id", r.id)
                    put("bytes", r.bytes)
                    put("pqOk", r.pqOk)
                    put("ms", r.ms)
                    put("atMs", r.atMs)
                    put("errorKind", r.errorKind)
                },
            )
        }
        return array.toString()
    }

    fun decode(text: String): List<BaseCheckRecord> {
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BaseCheckRecord>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val network = o.optString("network").trim()
            val id = o.optString("id").trim()
            if (network.isEmpty() || id.isEmpty()) continue
            out += BaseCheckRecord(
                network = network,
                id = id,
                bytes = o.optLong("bytes"),
                pqOk = o.optBoolean("pqOk"),
                ms = o.optLong("ms"),
                atMs = o.optLong("atMs"),
                errorKind = o.optString("errorKind"),
            )
        }
        return out
    }

    fun load(context: Context): List<BaseCheckRecord> =
        runCatching { File(context.filesDir, FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { decode(it) }.orEmpty()

    fun record(context: Context, network: String, result: BaseProbeResult): BaseCheckRecord? {
        if (network.isBlank() || result.id.isBlank()) return null
        val record = BaseCheckRecord(
            network = network,
            id = result.id,
            bytes = result.downloadedBytes,
            pqOk = result.pqOk,
            ms = result.ms,
            atMs = System.currentTimeMillis(),
            errorKind = result.errorKind,
        )
        val existing = load(context).filterNot { it.network == network && it.id == result.id }
        val merged = (existing + record).takeLast(MAX_RECORDS)
        runCatching { File(context.filesDir, FILE).writeText(encode(merged)) }
        return record
    }

    fun latest(context: Context, network: String): BaseCheckRecord? =
        load(context).filter { it.network == network }.maxByOrNull { it.atMs }

    fun summary(record: BaseCheckRecord?): String {
        if (record == null) return ""
        val pq = when {
            record.pqOk -> "PQ OK"
            record.errorKind.isBlank() -> "PQ FAIL"
            else -> "PQ ${BaseDiagnostics.errorLabel(record.errorKind)}"
        }
        return UiText.get(R.string.ui_b_ms, record.id, record.bytes, pq, record.ms)
    }
}
