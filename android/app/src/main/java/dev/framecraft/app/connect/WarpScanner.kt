package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

data class WarpScanProgress(
    val phase: String,
    val profile: String,
    val completed: Int,
    val total: Int,
    val found: Int,
)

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
    private const val CONCURRENCY = 10
    private const val TIMEOUT_MS = 2000
    private const val PROCESS_TIMEOUT_MS = 48_000L

    fun scan(
        context: Context,
        identity: WarpIdentity,
        timeoutMs: Int = TIMEOUT_MS,
        onProgress: (WarpScanProgress) -> Unit = {},
    ): Result<List<WarpScanResult>> = runCatching {
        val bin = WarpEngine.binary(context)
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_rezhimov_ne_ustanovlen))
        if (identity.privateKey.isBlank()) error(UiText.get(R.string.ui_net_klyucha_warp))
        val seeds = (WarpEndpoints.load(context) + BaseModeCatalog.verifiedEndpoints).distinct()
        val config = JSONObject()
            .put("privateKey", identity.privateKey)
            .put("endpoints", JSONArray(seeds))
            .put("reserved", JSONArray(identity.reserved))
            .put("timeoutMs", timeoutMs)
            .put("concurrency", CONCURRENCY)
        if (identity.peerPublicKey.isNotBlank()) config.put("peerPublicKey", identity.peerPublicKey)
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "scan-${System.currentTimeMillis()}.json")
        cfg.writeText(config.toString(), Charsets.UTF_8)
        try {
            val proc = ProcessBuilder(bin.absolutePath, "-action", "scan-warp", "-config", cfg.absolutePath)
                .redirectErrorStream(false)
                .start()
            val finalRef = AtomicReference<JSONObject?>(null)
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-scan-out", isDaemon = true) {
                runCatching {
                    proc.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (!trimmed.startsWith("{")) continue
                            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
                            if (obj.optString("type") == "progress") {
                                val progress = WarpScanProgress(
                                    phase = obj.optString("phase"),
                                    profile = obj.optString("profile"),
                                    completed = obj.optInt("completed", 0),
                                    total = obj.optInt("total", 0),
                                    found = obj.optInt("found", 0),
                                )
                                runCatching { onProgress(progress) }
                            } else if (obj.has("ok")) {
                                finalRef.set(obj)
                            }
                        }
                    }
                }
            }
            val errReader = thread(name = "framecraft-scan-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            if (!proc.waitFor(PROCESS_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(1000, TimeUnit.MILLISECONDS)
                error(UiText.get(R.string.ui_isteklo_vremya_skanirovaniya))
            }
            outReader.join(1500)
            errReader.join(1500)
            val obj = finalRef.get()
            val err = errBuf.toString()
            if (proc.exitValue() != 0 || obj == null || !obj.optBoolean("ok", false)) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                    ?: obj?.optString("error").orEmpty()
                error(msg.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_skanirovanie_ne_udalos))
            }
            parseResults(obj).also { results ->
                if (results.isNotEmpty()) {
                    WarpEndpoints.merge(context, results.map { it.endpoint })
                    val profile = ModeSecrets.WarpScanProfile(
                        profile = obj.optString("profile"),
                        i1 = obj.optString("i1"),
                        jc = obj.optInt("junkCount", 0),
                        jmin = obj.optInt("junkMin", 0),
                        jmax = obj.optInt("junkMax", 0),
                    )
                    if (profile.isValid()) ModeSecrets.saveWarpScanProfile(context, profile)
                }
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
