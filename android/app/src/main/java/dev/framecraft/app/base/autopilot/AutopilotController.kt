package dev.framecraft.app.base.autopilot
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.base.BaseProbeResult
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategies
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

object AutopilotController {
    const val SYNTH_ID = "autopilot-synth"
    private const val STORE_FILE = "autopilot_triplets.tsv"

    private val lock = Any()
    private val _state = MutableStateFlow(AutopilotSnapshot())
    val state: StateFlow<AutopilotSnapshot> = _state.asStateFlow()

    @Volatile
    private var loadedPath: String = ""

    @Volatile
    private var store = AutopilotTripletStore()

    private val genomeLearner = AutopilotGenomeLearner()

    fun storeFile(context: Context): File = File(context.applicationContext.filesDir, STORE_FILE)

    private fun ensureStore(context: Context): AutopilotTripletStore {
        val file = storeFile(context)
        if (loadedPath != file.absolutePath) {
            store = AutopilotTripletStore.load(file)
            loadedPath = file.absolutePath
        }
        return store
    }

    fun refreshCacheCount(context: Context): Int = synchronized(lock) {
        val count = ensureStore(context).count()
        _state.value = _state.value.copy(cachedTriplets = count)
        count
    }

    fun cached(context: Context, networkKey: String, ispAsn: String): AutopilotTriplet? = synchronized(lock) {
        ensureStore(context).lookup(networkKey, ispAsn)
    }

    fun onProbeStart(context: Context, networkKey: String, ispAsn: String, cached: AutopilotTriplet?) {
        synchronized(lock) {
            val count = ensureStore(context).count()
            val prev = _state.value
            _state.value = prev.copy(
                state = "probing",
                diagnosis = prev.diagnosis,
                fromCache = cached != null,
                activeLabel = cached?.label.orEmpty(),
                activeStrategyId = cached?.strategyId.orEmpty(),
                synthesizedArgs = cached?.args.orEmpty(),
                tspuProfile = cached?.tspuProfile.orEmpty(),
                genomeGeneration = 0,
                genomeNote = "",
                warpHint = false,
                cachedTriplets = count,
                networkKey = networkKey,
                ispAsn = ispAsn,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    fun finishProbe(
        context: Context,
        strategies: List<BaseStrategy>,
        results: List<BaseProbeResult>,
        isMobile: Boolean,
        controlOk: Boolean,
        measuredInTtl: Int? = null,
    ): AutopilotPlan? {
        val byId = strategies.associateBy { it.id }
        val observations = results.map { result ->
            val strategy = byId[result.id]
            ProbeObservation(
                strategyId = result.id,
                label = strategy?.label ?: result.id,
                args = strategy?.command.orEmpty(),
                ok = result.ok,
                pqOk = result.pqOk,
                bytes = result.downloadedBytes,
                ms = result.ms,
                errorKind = result.errorKind,
                attempts = result.attempts,
                successes = result.successes,
            )
        }
        val operator = runCatching { AutopilotAnalyzer.operatorProfile(context) }.getOrNull()
        val operatorKey = operator?.key.orEmpty()
        val profile = AutopilotAnalyzer.buildProfile(observations, measuredInTtl, isMobile, operatorKey)
        val plan = AutopilotSynthesizer.synthesize(observations, measuredInTtl, isMobile, operatorKey)
        val allFailed = results.isNotEmpty() && results.none { it.ok }
        synchronized(lock) {
            val currentStore = ensureStore(context)
            val cachedCount = currentStore.count()
            val netKey = _state.value.networkKey
            val isp = _state.value.ispAsn
            if (plan != null) {
                val fakePrimary = plan.groups.firstOrNull()?.let { AutopilotAnalyzer.hasFake(it) } == true
                genomeLearner.reset(plan.dslArgs, operatorKey, fakePrimary)
                val strategy = BaseStrategy(
                    id = SYNTH_ID,
                    name = UiText.get(R.string.ui_avto_497383, AutopilotAnalyzer.profileName(profile)),
                    description = UiText.get(R.string.ui_sintezirovannaya_strategiya_dlya_etoy_seti) +
                        operator?.label?.let { " · $it" }.orEmpty(),
                    tags = buildList {
                        addAll(listOf("auto", "tls", "universal", profile.networkKind))
                        if (operator != null) {
                            add(operator.key)
                            add("operator")
                        }
                    },
                    protocol = "any",
                    sni = "www.youtube.com",
                    weight = 250,
                    args = BaseStrategies.splitArgs(plan.dslArgs),
                )
                runCatching { BaseStrategies.saveAutopilot(context, strategy) }
            }
            val diagnosis = when {
                allFailed && controlOk -> "regional_whitelist"
                allFailed -> "all_blocked"
                profile.blockKind != TspuBlockKind.NONE -> profile.blockKind.tag
                else -> "clean"
            }
            val prev = _state.value
            _state.value = prev.copy(
                state = "ready",
                diagnosis = diagnosis,
                tspuProfile = plan?.tspuProfile ?: profile.compactTag(),
                synthesizedArgs = plan?.dslArgs.orEmpty(),
                activeLabel = plan?.primaryLabel ?: prev.activeLabel,
                activeStrategyId = plan?.primaryStrategyId ?: prev.activeStrategyId,
                recommendControl = allFailed,
                fromCache = false,
                cachedTriplets = cachedCount,
                networkKey = netKey,
                ispAsn = isp,
                whitelistSuspected = allFailed && controlOk,
                genomeGeneration = 0,
                genomeNote = "",
                warpHint = false,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        return plan
    }

    fun recordSuccess(
        context: Context,
        strategy: BaseStrategy,
        result: BaseProbeResult,
        networkKey: String,
        ispAsn: String,
        tspuProfile: String,
    ) {
        val score = AutopilotTripletStore.computeScore(
            rxBytes = result.downloadedBytes,
            totalMs = result.ms,
            handshakeMs = result.ms,
        )
        val record = AutopilotTriplet(
            networkKey = networkKey,
            ispAsn = ispAsn,
            strategyId = strategy.id,
            label = strategy.label,
            args = strategy.command,
            scoreBps = score,
            handshakeMs = result.ms,
            updatedAtMs = System.currentTimeMillis(),
            failures = 0,
            tspuProfile = tspuProfile,
        )
        synchronized(lock) {
            val current = ensureStore(context)
            current.recordSuccess(record)
            current.save(storeFile(context))
            _state.value = _state.value.copy(
                cachedTriplets = current.count(),
                activeLabel = strategy.label,
                activeStrategyId = strategy.id,
                fromCache = false,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    fun recordFailure(
        context: Context,
        strategyId: String,
        networkKey: String,
        ispAsn: String,
    ) {
        if (strategyId.isBlank()) return
        synchronized(lock) {
            val current = ensureStore(context)
            current.recordFailure(networkKey, ispAsn, strategyId)
            current.save(storeFile(context))
            _state.value = _state.value.copy(cachedTriplets = current.count())
        }
    }

    fun observeEngineStats(context: Context, statsJson: String, nowMs: Long = System.currentTimeMillis()) {
        val root = runCatching { JSONObject(statsJson) }.getOrNull() ?: return
        val rxBytes = root.optLong("rxBytes")
        synchronized(lock) {
            val snap = _state.value
            if (snap.state != "ready" || snap.synthesizedArgs.isBlank()) return
            val decision = genomeLearner.evaluate(rxBytes, 0, nowMs)
            if (!decision.changed && decision.dslArgs == null) return
            var nextArgs = snap.synthesizedArgs
            val mutated = decision.dslArgs
            if (!mutated.isNullOrBlank() && mutated != nextArgs) {
                nextArgs = mutated
                val strategy = BaseStrategy(
                    id = SYNTH_ID,
                    name = UiText.get(R.string.ui_avto_variant, decision.generation),
                    description = UiText.get(R.string.ui_podstroyka_avto, decision.reason),
                    tags = listOf("auto", "auto-variant"),
                    protocol = "any",
                    sni = "www.youtube.com",
                    weight = 260,
                    args = BaseStrategies.splitArgs(nextArgs),
                )
                runCatching { BaseStrategies.saveAutopilot(context, strategy) }
            }
            _state.value = snap.copy(
                synthesizedArgs = nextArgs,
                genomeGeneration = decision.generation,
                genomeNote = decision.reason,
                warpHint = decision.warpHint,
                updatedAtMs = nowMs,
            )
        }
    }

    fun markFailed(context: Context, failures: Int): AutopilotSnapshot {
        synchronized(lock) {
            val current = ensureStore(context)
            genomeLearner.reset("")
            _state.value = _state.value.copy(
                state = "failed",
                tspuProfile = "failures=$failures",
                cachedTriplets = current.count(),
                updatedAtMs = System.currentTimeMillis(),
            )
            return _state.value
        }
    }

    fun clearCache(context: Context) {
        synchronized(lock) {
            runCatching { storeFile(context).delete() }
            store = AutopilotTripletStore()
            genomeLearner.reset("")
            loadedPath = storeFile(context).absolutePath
            runCatching { BaseStrategies.clearAutopilot(context) }
            _state.value = AutopilotSnapshot(
                state = "idle",
                diagnosis = "idle",
                networkKey = _state.value.networkKey,
                ispAsn = _state.value.ispAsn,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }
}
