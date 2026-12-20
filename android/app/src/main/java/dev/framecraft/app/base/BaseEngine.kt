package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.tunnel.CoreController
import java.net.InetSocketAddress
import java.net.Socket

object BaseEngine {
    const val HOST = "127.0.0.1"
    const val PORT = 1080
    private const val SMART_BUDGET_MS = 30_000L
    private const val RESERVE_BUDGET_MS = 15_000L
    private const val RESERVE_PROBE_TIMEOUT_MS = 2000

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var worker: Thread? = null

    fun isRunning(): Boolean = running.get()

    fun start(context: Context, strategy: BaseStrategy, sni: String = "www.google.com"): Int {
        if (!DesyncProxy.available) return -2
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni)
        synchronized(lock) {
            if (running.get() || worker?.isAlive == true) stop()
            running.set(true)
            val t = Thread({
                val code = runCatching { DesyncProxy.jniStartProxy(args) }.getOrElse { error ->
                    CoreController.log("[base] движок: ${error.message ?: error.javaClass.simpleName}")
                    -1
                }
                if (code != 0) CoreController.log("[base] движок завершился с кодом $code")
                running.set(false)
            }, "desync-proxy")
            t.isDaemon = true
            worker = t
            t.start()
        }
        return 0
    }

    fun stop() {
        val w: Thread?
        synchronized(lock) {
            running.set(false)
            w = worker
            if (w != null && w.isAlive) {
                val readyBy = System.currentTimeMillis() + 2500
                while (w.isAlive && System.currentTimeMillis() < readyBy) {
                    val started = runCatching { DesyncProxy.jniIsProxyStarted() }.getOrDefault(true)
                    if (started) break
                    w.join(20)
                }
                if (w.isAlive && runCatching { DesyncProxy.jniIsProxyStarted() }.getOrDefault(true)) {
                    runCatching { DesyncProxy.jniStopProxy() }
                }
                val deadline = System.currentTimeMillis() + 4000
                while (w.isAlive && System.currentTimeMillis() < deadline) {
                    w.join(80)
                    if (w.isAlive) runCatching { DesyncProxy.jniStopProxy() }
                }
                if (w.isAlive) w.interrupt()
            } else {
                w?.join(80)
            }
            worker = null
        }
    }

    fun waitSocks(timeoutMs: Long = 4000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching {
                Socket().use { it.connect(InetSocketAddress(HOST, PORT), 300) }
                return true
            }
            if (!running.get()) return false
            Thread.sleep(120)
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
    ): String? = pickWithProbes(
        context = context,
        probeHost = probeHost,
        includeMl = true,
        excludeId = "",
        progress = log,
        isCancelled = { false },
    )

    fun autoPick(
        context: Context,
        probeHost: String,
        excludeId: String = "",
        progress: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): String? = pickWithProbes(
        context = context,
        probeHost = probeHost,
        includeMl = true,
        excludeId = excludeId,
        progress = progress,
        isCancelled = isCancelled,
    )

    private fun pickWithProbes(
        context: Context,
        probeHost: String,
        includeMl: Boolean,
        excludeId: String,
        progress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): String? {
        val dynamic = if (includeMl) {
            runCatching { BaseMlAnalyzer.refresh(context, probeReachability = false) }.getOrNull()
        } else {
            runCatching { BaseStrategies.dynamic(context) }.getOrNull()
        }
        val all = (listOfNotNull(dynamic) + BaseStrategies.candidates(context))
            .filter { it.id != excludeId && it.enabled && it.args.isNotEmpty() }
            .filter { includeMl || it.id != BaseMlAnalyzer.DYNAMIC_ID }
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<BaseStrategy> { it.id == BaseMlAnalyzer.DYNAMIC_ID }
                    .thenByDescending { it.weight },
            )
        if (all.isEmpty()) {
            progress("стратегии не найдены")
            return null
        }
        val primary = probeHost.trim().ifBlank { "www.google.com" }
        val fallback = if (primary == "www.google.com") "www.youtube.com" else "www.google.com"
        val targets = listOf(primary, fallback).distinct()
        val results = ArrayList<BaseProbeResult>()
        val deadline = System.currentTimeMillis() + SMART_BUDGET_MS
        for ((index, s) in all.withIndex()) {
            if (isCancelled()) break
            if (System.currentTimeMillis() > deadline) {
                progress("время подбора вышло · проверено ${index}/${all.size}")
                break
            }
            progress("проверка ${index + 1}/${all.size}: ${s.label}")
            val result = probeCandidate(context, s, primary, targets, 2500, isCancelled)
            results += result
            BaseMlAnalyzer.recordResult(context, s, result)
            progress(probeLine(result, s.label, result.downloadedBytes))
            if (result.ok && results.count { it.ok } >= 2) break
        }
        var best = BaseSmartPicker.rank(results)
        if (best == null && !isCancelled()) {
            val reserves = BaseCatalog.reserveCandidates(context)
                .filter { it.id != excludeId && it.enabled && it.args.isNotEmpty() }
            if (reserves.isNotEmpty()) {
                progress("резерв стратегий: ${reserves.size}")
                val reserveDeadline = System.currentTimeMillis() + RESERVE_BUDGET_MS
                for ((index, s) in reserves.withIndex()) {
                    if (isCancelled() || System.currentTimeMillis() > reserveDeadline) break
                    progress("резерв ${index + 1}/${reserves.size}: ${s.label}")
                    val result = probeCandidate(context, s, primary, targets, RESERVE_PROBE_TIMEOUT_MS, isCancelled)
                    results += result
                    progress(probeLine(result, s.label, result.downloadedBytes))
                    if (result.ok) break
                }
                best = BaseSmartPicker.rank(results)
            }
        }
        if (best != null) {
            val chosen = results.filter { it.id == best && it.ok }
                .maxByOrNull { BaseSmartPicker.score(it) }
            if (chosen != null) {
                val network = BaseSmartPicker.networkLabel(BaseSmartPicker.isWifi(context))
                BaseCheckCache.record(context, network, chosen)
            }
        }
        progress(if (best == null) "подбор: ничего не подошло" else "подбор: выбрана $best")
        return best
    }

    private fun probeCandidate(
        context: Context,
        strategy: BaseStrategy,
        primary: String,
        targets: List<String>,
        timeoutMs: Int,
        isCancelled: () -> Boolean,
    ): BaseProbeResult {
        val t0 = System.currentTimeMillis()
        val socks = start(context, strategy, strategy.sni.ifBlank { primary }) == 0 && waitSocks(1800)
        var download: BaseDownloadResult? = null
        var targetHost = primary
        if (socks) {
            for (host in targets) {
                if (isCancelled()) break
                val result = BaseProbe.download(host = host, timeoutMs = timeoutMs)
                if (result.ok) {
                    download = result
                    targetHost = host
                    break
                }
                if (download == null) download = result
            }
        }
        var attempts = if (download != null) 1 else 0
        var successes = if (download?.ok == true) 1 else 0
        if (download?.ok == true && !isCancelled()) {
            val confirmed = BaseProbe.download(host = targetHost, timeoutMs = timeoutMs)
            attempts = 2
            successes = if (confirmed.ok) 2 else 1
            if (!confirmed.ok) {
                CoreController.log("[base] нестабильная проба ${strategy.label}: ${BaseDiagnostics.errorLabel(confirmed.errorKind)}")
            }
        }
        val pq = if (download?.ok == true && !isCancelled()) {
            BaseProbe.pqTls(targetHost, timeoutMs = timeoutMs)
        } else {
            null
        }
        stop()
        val ms = System.currentTimeMillis() - t0
        val ok = download?.ok == true
        val errorKind = when {
            !socks -> "start"
            download == null -> "probe_error"
            !download.ok -> download.errorKind
            else -> ""
        }
        return BaseProbeResult(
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
    }

    private fun probeLine(result: BaseProbeResult, label: String, bytes: Long): String =
        buildString {
            append(if (result.ok) "OK" else "FAIL")
            append(" · $label")
            append(" · $bytes Б")
            if (result.pqOk) append(" · PQ OK")
            if (result.unstable) append(" · нестабильно")
            if (!result.ok) append(" · ${BaseDiagnostics.errorLabel(result.errorKind)}")
            append(" · ${result.ms} мс")
        }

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
            onProgress("Проверка ${index + 1}/${list.size} · ${strategy.label}")
            if (isCancelled()) break
            val result = evaluateStrategy(context, strategy, host, timeoutMs)
            results += result
            onProgress(
                buildString {
                    append(if (result.ok) "OK" else "FAIL")
                    append(" · ${result.downloadedBytes} Б")
                    append(" · PQ ").append(if (result.pqOk) "OK" else result.errorKind)
                    if (result.unstable) append(" · нестабильно")
                    append(" · ${result.ms} мс")
                },
            )
        }
        return results.sortedWith(
            compareByDescending<BaseProbeResult> { BaseSmartPicker.score(it) }.thenBy { it.ms },
        )
    }

    fun statsJson(): String = runCatching { DesyncProxy.jniGetStats() }.getOrNull().orEmpty()
}
