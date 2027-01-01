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
    private const val SMART_BUDGET_MS = 30_000L
    private const val RESERVE_BUDGET_MS = 15_000L
    private const val RESERVE_PROBE_TIMEOUT_MS = 2000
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
        val isMobile = !BaseSmartPicker.isWifi(context)
        val operator = runCatching { StrategyOperatorCatalog.profile(BaseSmartPicker.operatorKey(context)) }.getOrNull()
        val networkKey = runCatching { AutopilotAnalyzer.networkKey(context, isMobile) }.getOrDefault("default")
        val ispAsn = runCatching { AutopilotAnalyzer.ispTag(context, isMobile) }.getOrDefault("unknown")
        val cached = runCatching { AutopilotController.cached(context, networkKey, ispAsn) }.getOrNull()
        AutopilotController.onProbeStart(context, networkKey, ispAsn, cached)
        val cachedStrategy = cached?.takeIf { it.args.isNotBlank() }?.let { record ->
            BaseStrategy(
                id = record.strategyId,
                name = record.label.ifBlank { record.strategyId },
                description = UiText.get(R.string.ui_kesh_avto, AutopilotAnalyzer.profileLabel(record.tspuProfile)),
                tags = listOf("auto", "cache"),
                protocol = "any",
                sni = "www.google.com",
                weight = 300,
                args = BaseStrategies.splitArgs(record.args),
            )
        }
        val all = (listOfNotNull(dynamic, cachedStrategy) + BaseStrategies.candidates(context))
            .filter { it.id != excludeId && it.enabled && it.args.isNotEmpty() }
            .filter { includeMl || it.id != BaseMlAnalyzer.DYNAMIC_ID }
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<BaseStrategy> { cached?.strategyId == it.id }
                    .thenByDescending { AutopilotAnalyzer.hasYoutubeFilter(it.command) }
                    .thenByDescending { it.id == BaseMlAnalyzer.DYNAMIC_ID }
                    .thenByDescending { StrategyOperatorCatalog.affinity(it, operator, !isMobile) }
                    .thenByDescending { it.weight },
            )
        if (all.isEmpty()) {
            progress(UiText.get(R.string.ui_strategii_ne_naydeny))
            return null
        }
        val primary = probeHost.trim().ifBlank { "www.youtube.com" }
        val fallback = if (primary == "www.youtube.com") "www.google.com" else "www.youtube.com"
        val targets = listOf(primary, fallback).distinct()
        val results = ArrayList<BaseProbeResult>()
        val deadline = System.currentTimeMillis() + SMART_BUDGET_MS
        for ((index, s) in all.withIndex()) {
            if (isCancelled()) break
            if (System.currentTimeMillis() > deadline) {
                progress(UiText.get(R.string.ui_vremya_podbora_vyshlo_provereno, index, all.size))
                break
            }
            progress(UiText.get(R.string.ui_proverka_2f1a9c, index + 1, all.size, s.label))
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
                progress(UiText.get(R.string.ui_rezerv_strategiy, reserves.size))
                val reserveDeadline = System.currentTimeMillis() + RESERVE_BUDGET_MS
                for ((index, s) in reserves.withIndex()) {
                    if (isCancelled() || System.currentTimeMillis() > reserveDeadline) break
                    progress(UiText.get(R.string.ui_rezerv_11915e, index + 1, reserves.size, s.label))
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
                val strategy = all.firstOrNull { it.id == chosen.id }
                if (strategy != null) {
                    runCatching {
                        AutopilotController.recordSuccess(
                            context = context,
                            strategy = strategy,
                            result = chosen,
                            networkKey = networkKey,
                            ispAsn = ispAsn,
                            tspuProfile = "",
                        )
                    }
                }
            }
        }
        if (cached != null && best != cached.strategyId && results.any { it.id == cached.strategyId && !it.ok }) {
            runCatching { AutopilotController.recordFailure(context, cached.strategyId, networkKey, ispAsn) }
        }
        val controlOk = if (best == null && !isCancelled()) AutopilotNet.ruControlReachable() else false
        val plan = if (!isCancelled()) {
            runCatching {
                AutopilotController.finishProbe(
                    context = context,
                    strategies = all,
                    results = results,
                    isMobile = isMobile,
                    controlOk = controlOk,
                )
            }.getOrNull()
        } else {
            null
        }
        val resultId = if (plan != null && best != null && (plan.groups.size > 1 || plan.profile.shaper16kbDetected)) {
            AutopilotController.SYNTH_ID
        } else {
            best
        }
        progress(
            when {
                resultId == null -> UiText.get(R.string.ui_podbor_nichego_ne_podoshlo)
                resultId == AutopilotController.SYNTH_ID -> UiText.get(R.string.ui_podbor_sintezirovana_strategiya_avto)
                else -> UiText.get(R.string.ui_podbor_vybrana, resultId)
            },
        )
        return resultId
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
                CoreController.log(UiText.get(R.string.ui_base_nestabilnaya_proba, strategy.label, BaseDiagnostics.errorLabel(confirmed.errorKind)))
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
            append(UiText.get(R.string.ui_b_d2604c, bytes))
            if (result.pqOk) append(" · PQ OK")
            if (result.unstable) append(UiText.get(R.string.ui_nestabilno))
            if (!result.ok) append(" · ${BaseDiagnostics.errorLabel(result.errorKind)}")
            append(UiText.get(R.string.ui_ms_d6d74a, result.ms))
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
