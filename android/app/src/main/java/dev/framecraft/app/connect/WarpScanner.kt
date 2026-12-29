package dev.framecraft.app.connect

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class WarpScanResult(
    val endpoint: String,
    val avgRttMs: Long,
    val minRttMs: Long,
    val lossPercent: Int,
    val responses: Int,
    val probes: Int,
    val cookie: Boolean,
)

object WarpScanner {
    private const val CONCURRENCY = 56
    private const val PROBES = 2
    private const val TIMEOUT_MS = 950

    fun scan(
        context: Context,
        identity: WarpIdentity,
        count: Int = 56,
        timeoutMs: Int = TIMEOUT_MS,
        probes: Int = PROBES,
    ): Result<List<WarpScanResult>> = runCatching {
        val bin = WarpEngine.binary(context)
        if (!bin.isFile) error("модуль режимов не установлен")
        if (identity.privateKey.isBlank()) error("нет ключа WARP")
        val candidates = WarpEndpoints.scanCandidates(context, count)
        if (candidates.isEmpty()) error("нет точек для проверки")
        val config = JSONObject()
            .put("candidates", JSONArray(candidates))
            .put("privateKey", identity.privateKey)
            .put("timeoutMs", timeoutMs)
            .put("concurrency", CONCURRENCY)
            .put("probes", probes)
            .put("junkCount", 4)
            .put("junkMin", 10)
            .put("junkMax", 50)
        if (identity.peerPublicKey.isNotBlank()) config.put("peerPublicKey", identity.peerPublicKey)
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "scan-${System.currentTimeMillis()}.json")
        cfg.writeText(config.toString(), Charsets.UTF_8)
        try {
            val proc = ProcessBuilder(bin.absolutePath, "-action", "scan-warp", "-config", cfg.absolutePath)
                .redirectErrorStream(false)
                .start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-scan-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-scan-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            val batches = (candidates.size + CONCURRENCY - 1) / CONCURRENCY
            val waitMs = (timeoutMs + 100L) * probes.coerceAtLeast(1) * batches.coerceAtLeast(1) + 5000L
            if (!proc.waitFor(waitMs.coerceAtMost(45_000L), TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(1000, TimeUnit.MILLISECONDS)
                error("истекло время сканирования")
            }
            outReader.join(1500)
            errReader.join(1500)
            val out = outBuf.toString()
            val err = errBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val obj = runCatching { JSONObject(text) }.getOrNull()
            if (proc.exitValue() != 0 || obj == null || !obj.optBoolean("ok", false)) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                    ?: obj?.optString("error").orEmpty()
                error(msg.takeIf { it.isNotBlank() } ?: "сканирование не удалось")
            }
            parseResults(obj).also { results ->
                if (results.isNotEmpty()) WarpEndpoints.merge(context, results.map { it.endpoint })
            }
        } finally {
            runCatching { cfg.delete() }
        }
    }

    private fun parseResults(root: JSONObject): List<WarpScanResult> {
        val array = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<WarpScanResult>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val endpoint = item.optString("endpoint").trim()
            if (endpoint.isEmpty() || !WarpEndpoints.valid(endpoint)) continue
            out += WarpScanResult(
                endpoint = endpoint,
                avgRttMs = item.optLong("avgRttMs", 0L).coerceAtLeast(0L),
                minRttMs = item.optLong("minRttMs", 0L).coerceAtLeast(0L),
                lossPercent = item.optInt("lossPercent", 0).coerceIn(0, 100),
                responses = item.optInt("responses", 0),
                probes = item.optInt("probes", 0),
                cookie = item.optBoolean("cookie", false),
            )
        }
        return out.sortedWith(compareBy<WarpScanResult> { it.lossPercent }.thenBy { it.avgRttMs })
    }
}
