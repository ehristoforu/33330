package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.tunnel.CoreController
import java.net.InetSocketAddress
import java.net.Socket

object BaseEngine {
    const val HOST = "127.0.0.1"
    const val PORT = 1080
    private const val SMART_BUDGET_MS = 18_000L

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var worker: Thread? = null

    fun isRunning(): Boolean = running.get()

    fun start(context: Context, strategy: BaseStrategy, sni: String = "www.google.com"): Int {
        if (!DesyncProxy.available) return -2
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni)
        synchronized(lock) {
            if (running.get() || worker?.isAlive == true) return -1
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
    ): String? {
        val strategies = BaseStrategies.candidates(context)
            .filter { it.id != BaseMlAnalyzer.DYNAMIC_ID }
            .distinctBy { it.id }
        if (strategies.isEmpty()) {
            log("стратегии не найдены")
            return null
        }
        for ((i, s) in strategies.withIndex()) {
            log("проверка ${i + 1}/${strategies.size}: ${s.label}")
            if (start(context, s, s.sni.ifBlank { probeHost }) != 0) {
                log("движок не поднялся")
                BaseEngine.stop()
                continue
            }
            val socks = waitSocks(2500)
            val download = if (socks) BaseProbe.download(probeHost, timeoutMs = 4000) else null
            val pq = if (download?.ok == true) BaseProbe.pqTls(probeHost, timeoutMs = 4000) else null
            stop()
            if (download?.ok == true) {
                val pqNote = when {
                    pq == null -> ""
                    pq.ok -> " · PQ-TLS OK"
                    else -> " · PQ-TLS ${BaseDiagnostics.errorLabel(pq.errorKind)}"
                }
                log("подходит ${s.label}: ${download.bytes} Б$pqNote")
                return s.id
            }
            val why = when {
                !socks -> "SOCKS не ответил"
                download == null -> "проба не выполнена"
                download.errorKind.isNotBlank() -> BaseDiagnostics.errorLabel(download.errorKind)
                else -> "проба не прошла"
            }
            log("не подошла ${s.label}: $why")
            Thread.sleep(150)
        }
        log("ни одна стратегия не прошла проверку")
        return null
    }

    fun autoPick(
        context: Context,
        probeHost: String,
        excludeId: String = "",
        progress: (String) -> Unit = {},
    ): String? = pickWithProbes(
        context = context,
        probeHost = probeHost,
        includeMl = false,
        excludeId = excludeId,
        progress = progress,
    )

    fun smartPick(
        context: Context,
        probeHost: String,
        progress: (String) -> Unit = {},
    ): String? = pickWithProbes(
        context = context,
        probeHost = probeHost,
        includeMl = true,
        excludeId = "",
        progress = progress,
    )

    private fun pickWithProbes(
        context: Context,
        probeHost: String,
        includeMl: Boolean,
        excludeId: String,
        progress: (String) -> Unit,
    ): String? {
        val dynamic = if (includeMl) runCatching { BaseMlAnalyzer.refresh(context) }.getOrNull() else null
        val staticList = BaseStrategies.candidates(context)
        val all = (listOfNotNull(dynamic) + staticList)
            .filter { it.id != excludeId && it.enabled && it.args.isNotEmpty() }
            .filter { includeMl || it.id != BaseMlAnalyzer.DYNAMIC_ID }
            .distinctBy { it.id }
        if (all.isEmpty()) {
            progress("стратегии не найдены")
            return null
        }
        val results = ArrayList<BaseProbeResult>()
        val deadline = System.currentTimeMillis() + SMART_BUDGET_MS
        for ((pi, phase) in BaseSmartPicker.phases.withIndex()) {
            val candidates = BaseSmartPicker.candidatesFor(all, phase, limit = 5).distinctBy { it.id }
            for (s in candidates) {
                if (System.currentTimeMillis() > deadline) break
                progress("подбор ${pi + 1}/3 · ${phase.name} · ${s.label}")
                val t0 = System.currentTimeMillis()
                val started = start(context, s, s.sni.ifBlank { probeHost }) == 0 && waitSocks(1500)
                val download = if (started) {
                    BaseProbe.download(
                        host = phase.host,
                        path = phase.path,
                        minBytes = phase.minBytes,
                        timeoutMs = 3000,
                    )
                } else {
                    null
                }
                val pq = if (download?.ok == true && phase.requiresPq) {
                    BaseProbe.pqTls(phase.host, timeoutMs = 3000)
                } else {
                    null
                }
                val ms = System.currentTimeMillis() - t0
                stop()
                val ok = download?.ok == true && (!phase.requiresPq || pq?.ok == true)
                val errorKind = when {
                    !started -> "start"
                    download == null -> "probe_error"
                    !download.ok -> download.errorKind
                    phase.requiresPq && pq?.ok != true -> pq?.errorKind ?: "pq_failed"
                    else -> ""
                }
                val result = BaseProbeResult(
                    id = s.id,
                    phase = pi,
                    ok = ok,
                    ms = ms,
                    downloadedBytes = download?.bytes ?: 0L,
                    pqOk = pq?.ok == true,
                    errorKind = errorKind,
                )
                results += result
                BaseMlAnalyzer.recordResult(context, s, result)
                progress(
                    buildString {
                        append(if (ok) "OK" else "FAIL")
                        append(" · ${result.downloadedBytes} Б")
                        if (phase.requiresPq) {
                            append(" · PQ ").append(
                                if (result.pqOk) "OK" else BaseDiagnostics.errorLabel(result.errorKind),
                            )
                        }
                        append(" · ${ms} мс")
                    },
                )
                if (results.count { it.ok } >= 2) break
            }
            if (results.count { it.ok } >= 2) break
        }
        val best = BaseSmartPicker.rank(results)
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

    fun evaluateStrategy(
        context: Context,
        strategy: BaseStrategy,
        host: String = "www.youtube.com",
        timeoutMs: Int = 4500,
    ): BaseProbeResult {
        val t0 = System.currentTimeMillis()
        val started = start(context, strategy, strategy.sni.ifBlank { host }) == 0 && waitSocks(1500)
        val download = if (started) BaseProbe.download(host = host, timeoutMs = timeoutMs) else null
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
