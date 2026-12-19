package dev.framecraft.app.base

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object BaseTestCache {
    private const val FILE = "base_test_results.json"
    private const val MAX_RESULTS = 64

    fun encode(results: List<BaseStrategyTestResult>): String {
        val arr = JSONArray()
        results.forEach { r ->
            val domains = JSONArray()
            r.domains.forEach { d ->
                domains.put(
                    JSONObject()
                        .put("domain", d.domain)
                        .put("ok", d.ok)
                        .put("ms", d.ms)
                        .put("bytes", d.bytes)
                        .put("pqOk", d.pqOk)
                        .put("errorKind", d.errorKind),
                )
            }
            arr.put(
                JSONObject()
                    .put("strategyId", r.strategyId)
                    .put("strategyLabel", r.strategyLabel)
                    .put("profileId", r.profileId)
                    .put("atMs", r.atMs)
                    .put("oob", r.oob)
                    .put("domains", domains),
            )
        }
        return arr.toString()
    }

    fun decode(text: String): List<BaseStrategyTestResult> {
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BaseStrategyTestResult>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("strategyId").trim()
            if (id.isEmpty()) continue
            val domainsArr = o.optJSONArray("domains") ?: JSONArray()
            val domains = ArrayList<BaseDomainResult>()
            for (j in 0 until domainsArr.length()) {
                val d = domainsArr.optJSONObject(j) ?: continue
                val domain = d.optString("domain").trim()
                if (domain.isEmpty()) continue
                domains += BaseDomainResult(
                    domain = domain,
                    ok = d.optBoolean("ok"),
                    ms = d.optLong("ms"),
                    bytes = d.optLong("bytes"),
                    pqOk = d.optBoolean("pqOk"),
                    errorKind = d.optString("errorKind"),
                )
            }
            out += BaseStrategyTestResult(
                strategyId = id,
                strategyLabel = o.optString("strategyLabel").ifBlank { id },
                profileId = o.optString("profileId").ifBlank { BaseTestProfiles.ID_QUICK },
                domains = domains,
                atMs = o.optLong("atMs"),
                oob = o.optBoolean("oob", false),
            )
        }
        return out
    }

    fun load(context: Context): List<BaseStrategyTestResult> =
        runCatching { File(context.filesDir, FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { decode(it) }.orEmpty()

    fun save(context: Context, result: BaseStrategyTestResult) {
        val existing = load(context).filterNot { it.strategyId == result.strategyId && it.profileId == result.profileId }
        val merged = (existing + result).takeLast(MAX_RESULTS)
        runCatching { File(context.filesDir, FILE).writeText(encode(merged)) }
    }

    fun replaceAll(context: Context, results: List<BaseStrategyTestResult>) {
        runCatching { File(context.filesDir, FILE).writeText(encode(results.takeLast(MAX_RESULTS))) }
    }

    fun latestFor(context: Context, strategyId: String, profileId: String? = null): BaseStrategyTestResult? =
        load(context).filter { it.strategyId == strategyId && (profileId == null || it.profileId == profileId) }
            .maxByOrNull { it.atMs }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
    }
}
