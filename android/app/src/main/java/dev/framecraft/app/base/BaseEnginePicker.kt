package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.base.autopilot.AutopilotNet
import dev.framecraft.app.tunnel.CoreController

private const val SMART_BUDGET_MS = 30_000L
private const val RESERVE_BUDGET_MS = 15_000L
private const val RESERVE_PROBE_TIMEOUT_MS = 2000

internal fun basePickStrategy(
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

internal fun baseAutoPick(
    context: Context,
    probeHost: String,
    excludeId: String,
    progress: (String) -> Unit,
    isCancelled: () -> Boolean,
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
    val socks = BaseEngine.start(context, strategy, strategy.sni.ifBlank { primary }) == 0 && BaseEngine.waitSocks(1800)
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
    BaseEngine.stop()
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
