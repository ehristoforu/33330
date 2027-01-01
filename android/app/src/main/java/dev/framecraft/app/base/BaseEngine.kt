package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.ParcelFileDescriptor
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.base.autopilot.AutopilotNet
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.network.FrameCraftNetworkHelper
import dev.framecraft.app.tunnel.CoreController
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object BaseEngine {
    const val HOST = "127.0.0.1"
    const val PORT = 1080
    private const val DEFAULT_MTU = 1500

    private val running = AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var process: Process? = null
    @Volatile private var lastStats: String = ""

    fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libframecraft_base.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun isRunning(): Boolean = running.get() && process?.isAlive == true

    fun start(context: Context, strategy: BaseStrategy, sni: String = "www.google.com"): Int {
        if (!available(context)) return -2
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni).toMutableList()
        val dns = FrameCraftNetworkHelper.dnsServers(context).filterNot { it.startsWith("198.18.") }
        if (dns.isNotEmpty()) args += listOf("-dns-servers", dns.joinToString(","))
        return launch(context, args)
    }

    fun startWithTun(
        context: Context,
        strategy: BaseStrategy,
        sni: String,
        tunFd: ParcelFileDescriptor,
        mtu: Int = DEFAULT_MTU,
        extraArgs: List<String> = emptyList(),
    ): Int {
        if (!available(context)) return -2
        val sock = CoreController.tunSockPath(context)
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni).toMutableList()
        args += listOf("-tun-sock", sock, "-mtu", mtu.toString())
        if (extraArgs.isNotEmpty()) args += extraArgs
        val dns = FrameCraftNetworkHelper.dnsServers(context).filterNot { it.startsWith("198.18.") }
        if (dns.isNotEmpty()) args += listOf("-dns-servers", dns.joinToString(","))
        val code = launch(context, args)
        if (code != 0) return code
        if (!CoreController.serveTunFd(sock, tunFd)) {
            stop()
            return -3
        }
        return 0
    }

    private fun launch(context: Context, args: List<String>): Int {
        stop()
        val bin = binary(context)
        if (!bin.isFile) return -2
        val proc = synchronized(lock) {
            val started = runCatching {
                ProcessBuilder(listOf(bin.absolutePath) + args)
                    .redirectErrorStream(true)
                    .start()
            }.getOrElse { error ->
                CoreController.log(UiText.get(R.string.ui_base_dvizhok, error.message ?: error.javaClass.simpleName))
                return -1
            }
            process = started
            lastStats = ""
            running.set(true)
            started
        }
        val reader = Thread({
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { input ->
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.startsWith("STATS|")) {
                            lastStats = line.removePrefix("STATS|")
                        } else if (line.isNotBlank()) {
                            CoreController.log(line)
                        }
                    }
                }
            } catch (error: Throwable) {
                if (process === proc && running.get()) {
                    CoreController.log(UiText.get(R.string.ui_base_chtenie_logov, error.message ?: error.javaClass.simpleName))
                }
            } finally {
                if (process === proc) running.set(false)
            }
        }, "framecraft-base-log")
        reader.isDaemon = true
        reader.start()
        return 0
    }

    fun stop() {
        val proc: Process?
        synchronized(lock) {
            running.set(false)
            proc = process
            process = null
            lastStats = ""
        }
        if (proc == null) return
        runCatching { proc.destroy() }
        if (!runCatching { proc.waitFor(700, TimeUnit.MILLISECONDS) }.getOrDefault(true)) {
            runCatching { proc.destroyForcibly() }
            runCatching { proc.waitFor(400, TimeUnit.MILLISECONDS) }
        }
        runCatching { proc.inputStream.close() }
        runCatching { proc.errorStream.close() }
        runCatching { proc.outputStream.close() }
    }

    fun waitSocks(timeoutMs: Long = 4000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching {
                Socket().use { it.connect(InetSocketAddress(HOST, PORT), 300) }
                return true
            }
            if (!isRunning()) return false
            Thread.sleep(40)
        }
        return false
    }

    fun probe(host: String, timeoutMs: Int = 4000, minBytes: Int = BaseProbe.DEFAULT_MIN_BYTES): Boolean =
        BaseProbe.download(host = host, minBytes = minBytes, timeoutMs = timeoutMs).ok

    fun probePq(host: String, timeoutMs: Int = 4000): Boolean =
        BaseProbe.pqTls(host = host, timeoutMs = timeoutMs).ok

    fun pickStrategy(
        context: Context,
        probeHost: String,
        log: (String) -> Unit,
    ): String? = basePickStrategy(context, probeHost, log)

    fun autoPick(
        context: Context,
        probeHost: String,
        excludeId: String = "",
        progress: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): String? = baseAutoPick(context, probeHost, excludeId, progress, isCancelled)

    fun evaluateStrategy(
        context: Context,
        strategy: BaseStrategy,
        host: String = "www.youtube.com",
        timeoutMs: Int = 4500,
    ): BaseProbeResult {
        val t0 = System.currentTimeMillis()
        val started = start(context, strategy, strategy.sni.ifBlank { host }) == 0 && waitSocks(1500)
        val download = if (started) BaseProbe.download(host = host, timeoutMs = timeoutMs) else null
        var attempts = if (download != null) 1 else 0
        var successes = if (download?.ok == true) 1 else 0
        if (download?.ok == true) {
            val confirmed = BaseProbe.download(host = host, timeoutMs = timeoutMs)
            attempts = 2
            successes = if (confirmed.ok) 2 else 1
        }
        val pq = if (download?.ok == true) BaseProbe.pqTls(host = host, timeoutMs = timeoutMs) else null
        stop()
        val ms = System.currentTimeMillis() - t0
        val ok = download?.ok == true
        val errorKind = when {
            !started -> "start"
            download == null -> "probe_error"
            !download.ok -> download.errorKind
            pq?.ok != true -> pq?.errorKind ?: "pq_failed"
            else -> ""
        }
        val result = BaseProbeResult(
            id = strategy.id,
            phase = 0,
            ok = ok,
            ms = ms,
            downloadedBytes = download?.bytes ?: 0L,
            pqOk = pq?.ok == true,
            errorKind = errorKind,
            attempts = attempts,
            successes = successes,
        )
        BaseMlAnalyzer.recordResult(context, strategy, result)
        return result
    }

    fun batchPick(
        context: Context,
        strategies: List<BaseStrategy>,
        quickLimit: Int = 0,
        host: String = "www.youtube.com",
        timeoutMs: Int = 4500,
        onProgress: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): List<BaseProbeResult> {
        val list = if (quickLimit > 0) strategies.take(quickLimit) else strategies
        val results = ArrayList<BaseProbeResult>()
        for ((index, strategy) in list.withIndex()) {
            if (isCancelled()) break
            onProgress(UiText.get(R.string.ui_proverka_ab3035, index + 1, list.size, strategy.label))
            if (isCancelled()) break
            val result = evaluateStrategy(context, strategy, host, timeoutMs)
            results += result
            onProgress(
                buildString {
                    append(if (result.ok) "OK" else "FAIL")
                    append(UiText.get(R.string.ui_b_d2604c, result.downloadedBytes))
                    append(" · PQ ").append(if (result.pqOk) "OK" else result.errorKind)
                    if (result.unstable) append(UiText.get(R.string.ui_nestabilno))
                    append(UiText.get(R.string.ui_ms_d6d74a, result.ms))
                },
            )
        }
        return results.sortedWith(
            compareByDescending<BaseProbeResult> { BaseSmartPicker.score(it) }.thenBy { it.ms },
        )
    }

    fun statsJson(): String = lastStats
}
