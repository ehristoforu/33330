package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object ProtonProbe {
    data class Hit(val index: Int, val rttMs: Long, val endpoint: String)

    fun probeMany(
        context: Context,
        payloads: List<JSONObject>,
        timeoutMs: Long = 2500L,
        concurrency: Int = 12,
        shouldStop: () -> Boolean = { false },
    ): Result<Hit?> = runCatching {
        if (payloads.isEmpty()) return@runCatching null
        val bin = WarpEngine.binary(context)
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_rezhimov_ne_ustanovlen))
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "probe-many-${System.currentTimeMillis()}-${System.nanoTime()}.json")
        val arr = JSONArray()
        payloads.forEach { arr.put(it) }
        cfg.writeText(
            JSONObject()
                .put("timeoutMs", timeoutMs)
                .put("concurrency", concurrency)
                .put("configs", arr)
                .toString(),
            Charsets.UTF_8,
        )
        try {
            val proc = ProcessBuilder(bin.absolutePath, "-action", "probe-many", "-config", cfg.absolutePath)
                .redirectErrorStream(false)
                .start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-probemany-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-probemany-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            val batches = (payloads.size + concurrency - 1) / concurrency
            val deadline = System.currentTimeMillis() + timeoutMs * batches + 6000L
            while (proc.isAlive && System.currentTimeMillis() < deadline) {
                if (shouldStop()) {
                    proc.destroyForcibly()
                    proc.waitFor(600, TimeUnit.MILLISECONDS)
                    return@runCatching null
                }
                proc.waitFor(150, TimeUnit.MILLISECONDS)
            }
            if (proc.isAlive) {
                proc.destroyForcibly()
                proc.waitFor(600, TimeUnit.MILLISECONDS)
                return@runCatching null
            }
            outReader.join(1000)
            errReader.join(1000)
            val out = outBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val obj = runCatching { JSONObject(text) }.getOrNull() ?: return@runCatching null
            if (proc.exitValue() != 0 || !obj.optBoolean("ok", false)) return@runCatching null
            val index = obj.optInt("index", -1)
            if (index !in payloads.indices) return@runCatching null
            Hit(index, obj.optLong("rttMs", 0L), obj.optString("endpoint", ""))
        } finally {
            runCatching { cfg.delete() }
        }
    }
}
