package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object WarpEngine {
    private val lock = Any()
    @Volatile
    private var process: Process? = null
    @Volatile
    private var lastDirectLine: String = ""

    fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libframecraft_modes.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun lastDirectOutput(): String = lastDirectLine

    fun enroll(context: Context, deviceName: String = android.os.Build.MODEL ?: "Android", timeoutMs: Long = 90000L): Result<WarpIdentity> =
        runCatching {
            val bin = binary(context)
            if (!bin.isFile) error(UiText.get(R.string.ui_modul_rezhimov_ne_ustanovlen))
            val proc = ProcessBuilder(bin.absolutePath, "-action", "enroll-warp")
                .redirectErrorStream(false)
                .start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-enroll-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-enroll-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(1000, TimeUnit.MILLISECONDS)
                error(UiText.get(R.string.ui_isteklo_vremya_ozhidaniya))
            }
            outReader.join(1500)
            errReader.join(1500)
            val out = outBuf.toString()
            val err = errBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val identity = WarpIdentity.fromJson(text)
            if (proc.exitValue() != 0 || identity == null || !identity.isValid()) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                error(msg?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_ne_udalos_poluchit_klyuch_warp))
            }
            identity
        }

    fun startDirect(context: Context, configJson: String, tunSock: String, onLine: (String) -> Unit): Result<Unit> =
        runCatching {
            val bin = binary(context)
            if (!bin.isFile) error(UiText.get(R.string.ui_modul_rezhimov_ne_ustanovlen))
            stop()
            val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
            val cfg = File(dir, "direct-${System.currentTimeMillis()}.json")
            cfg.writeText(configJson, Charsets.UTF_8)
            val proc = ProcessBuilder(bin.absolutePath, "-action", "run-direct", "-config", cfg.absolutePath, "-tun-sock", tunSock)
                .redirectErrorStream(true)
                .start()
            lastDirectLine = ""
            synchronized(lock) { process = proc }
            Thread({
                try {
                    proc.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isNotBlank()) {
                                lastDirectLine = line
                                onLine(line)
                            }
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { cfg.delete() }
                }
            }, "framecraft-warp-log").apply { isDaemon = true }.start()
        }

    fun probeAwg(context: Context, configJson: String, timeoutMs: Long = 4200L): Result<Long> = runCatching {
        val bin = binary(context)
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_rezhimov_ne_ustanovlen))
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "probe-${System.currentTimeMillis()}-${System.nanoTime()}.json")
        cfg.writeText(configJson, Charsets.UTF_8)
        try {
            val proc = ProcessBuilder(
                bin.absolutePath,
                "-action",
                "probe-awg",
                "-config",
                cfg.absolutePath,
                "-timeout-ms",
                timeoutMs.toString(),
            ).redirectErrorStream(false).start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-probe-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-probe-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            if (!proc.waitFor(timeoutMs + 3000L, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(1000, TimeUnit.MILLISECONDS)
                error(UiText.get(R.string.ui_isteklo_vremya_ozhidaniya))
            }
            outReader.join(1000)
            errReader.join(1000)
            val out = outBuf.toString()
            val err = errBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val obj = runCatching { JSONObject(text) }.getOrNull()
            if (proc.exitValue() != 0 || obj == null || !obj.optBoolean("ok", false)) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                    ?: obj?.optString("error").orEmpty()
                error(msg.ifBlank { UiText.get(R.string.ui_awg_ne_otvetil) })
            }
            obj.optLong("rttMs", 0L)
        } finally {
            runCatching { cfg.delete() }
        }
    }

    fun isRunning(): Boolean = process?.isAlive == true

    fun startMasque(
        context: Context,
        deviceName: String = android.os.Build.MODEL ?: "Android",
    ): Result<String> = warpStartMasque(context, deviceName)

    fun isInspectOk(raw: String?): Boolean = warpIsInspectOk(raw)

    fun buildMasqueConfig(
        settings: dev.framecraft.app.data.AppSettings,
        identityJson: String,
        transportOverride: String = "",
        portableJson: String = "",
    ): String = warpBuildMasqueConfig(settings, identityJson, transportOverride, portableJson)

    fun extractIdentityAddress(identityJson: String): Pair<String, String?> = warpExtractIdentityAddress(identityJson)

    fun sanitizeMasqueEndpoint(raw: String): Pair<String?, String?> = warpSanitizeMasqueEndpoint(raw)

    fun startMasqueSession(
        context: Context,
        tunFd: Int,
        callback: MasqueServiceCallback,
        timeoutMs: Long = 8000L,
    ): Result<String> = warpStartMasqueSession(context, tunFd, callback, timeoutMs)

    fun stopMasque() = warpStopMasque()

    fun masqueStatusJson(): String = warpMasqueStatusJson()

    fun stop() {
        val proc = synchronized(lock) {
            val p = process
            process = null
            p
        }
        if (proc == null) return
        runCatching { proc.destroy() }
        if (!runCatching { proc.waitFor(700, TimeUnit.MILLISECONDS) }.getOrDefault(true)) {
            runCatching { proc.destroyForcibly() }
            runCatching { proc.waitFor(1500, TimeUnit.MILLISECONDS) }
        }
    }
}
