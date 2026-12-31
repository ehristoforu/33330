package dev.framecraft.app.connect

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit

internal object LanternProcess {
    private val processLock = Any()
    private val portRegex = Regex("LANTERN_CONTROL_PORT=(\\d+)")

    @Volatile private var process: Process? = null
    @Volatile private var logThread: Thread? = null
    @Volatile private var stopThread: Thread? = null

    fun current(): Process? = process

    fun isAlive(): Boolean = process?.isAlive == true

    fun start(
        context: Context,
        bin: File,
        root: File,
        data: File,
        logs: File,
        socksPort: Int,
        token: String,
        pool: String,
        locale: String,
        warpSocksPort: Int = 0,
        onPort: (Int) -> Unit,
        onLine: (String, String) -> Unit,
    ): Process {
        val builder = ProcessBuilder(
            bin.absolutePath,
            "--data-dir", data.absolutePath,
            "--log-dir", logs.absolutePath,
            "--socks-address", "127.0.0.1:$socksPort",
            "--control-socket", "127.0.0.1:0",
            "--control-token", token,
            "--locale", locale,
        )
        builder.directory(root)
        builder.redirectErrorStream(true)
        builder.environment()["HOME"] = context.filesDir.absolutePath
        builder.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
        builder.environment()["RADIANCE_POOL"] = pool
        builder.environment()["RADIANCE_LOG_LEVEL"] = "warn"
        if (warpSocksPort > 0) {
            val socks = "127.0.0.1:$warpSocksPort"
            builder.environment()["FRAMECRAFT_WARP_SOCKS"] = socks
            val proxy = "socks5://$socks"
            builder.environment()["HTTP_PROXY"] = proxy
            builder.environment()["HTTPS_PROXY"] = proxy
            builder.environment()["ALL_PROXY"] = proxy
            builder.environment()["http_proxy"] = proxy
            builder.environment()["https_proxy"] = proxy
            builder.environment()["all_proxy"] = proxy
        }
        val started = builder.start()
        synchronized(processLock) {
            process = started
            logThread = Thread({
                runCatching {
                    BufferedReader(InputStreamReader(started.inputStream)).forEachLine { line ->
                        if (line.isBlank()) return@forEachLine
                        portRegex.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { port ->
                            if (port in 1..65535) onPort(port)
                        }
                        val clean = line.replace(token, "[REDACTED]")
                        onLine(clean, clean.lowercase(Locale.ROOT))
                    }
                }
            }, "lantern-log").apply {
                isDaemon = true
                start()
            }
        }
        return started
    }

    fun stop() {
        synchronized(processLock) {
            val proc = process
            process = null
            if (proc == null) return
            val oldLog = logThread
            logThread = null
            runCatching { proc.destroy() }
            val thread = Thread({
                runCatching {
                    if (proc.isAlive && !proc.waitFor(3, TimeUnit.SECONDS)) {
                        proc.destroyForcibly()
                        proc.waitFor(2, TimeUnit.SECONDS)
                    }
                }
                runCatching { oldLog?.join(500L) }
                synchronized(processLock) {
                    if (stopThread === Thread.currentThread()) stopThread = null
                }
            }, "lantern-stop").apply { isDaemon = true }
            stopThread = thread
            thread.start()
        }
    }

    fun awaitPreviousStop() {
        val pending = stopThread
        if (pending != null && pending.isAlive) {
            pending.join(6_000L)
            check(!pending.isAlive) { "previous Lantern process is still shutting down" }
        }
    }

    fun controlAlive(timeoutMs: Int): Boolean = runCatching {
        LanternControl.request("GET", "/health", timeoutMs = timeoutMs).optBoolean("ok")
    }.getOrDefault(false)

    fun connectRequest(timeoutSeconds: Long): JSONObject =
        LanternControl.request(
            "POST",
            "/connect",
            JSONObject().put("timeout_seconds", timeoutSeconds),
            timeoutMs = 190_000,
        )
}
