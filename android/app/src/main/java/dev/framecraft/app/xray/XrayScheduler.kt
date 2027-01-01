package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.thread

data class XrayRefreshState(
    val busy: Boolean = false,
    val lastAttemptMs: Long = 0L,
    val lastSuccessMs: Long = 0L,
    val updatedSources: Int = 0,
    val failedSources: Int = 0,
    val error: String = "",
)

data class RayRefreshOutcome(
    val result: XrayRefreshResult,
    val library: RayLibrary,
)

object XrayScheduler {
    const val FROZEN = true
    private const val JOB_ID = 7311
    private const val PERIOD_MS = 30L * 60_000L

    private val runLock = Any()
    private val _state = MutableStateFlow(XrayRefreshState())
    val state: StateFlow<XrayRefreshState> = _state

    @Volatile
    private var busy = false

    fun activeGroup(mode: String, wifiNetwork: Boolean): String =
        XrayCatalog.groupForMode(mode, wifiNetwork)

    private fun successAt(cache: XrayCache, library: RayLibrary, groups: Set<String>): Long {
        val builtin = cache.sources.filter { it.group in groups }.maxOfOrNull { it.lastOkMs } ?: 0L
        val custom = library.subscriptions.filter { it.enabled }.maxOfOrNull { it.lastOkMs } ?: 0L
        return maxOf(builtin, custom)
    }

    fun refreshBlocking(
        context: Context,
        groups: Set<String>,
        yandexProxy: Boolean,
    ): XrayRefreshResult = synchronized(runLock) {
        val appContext = context.applicationContext ?: context
        if (FROZEN) return@synchronized XrayRefreshResult(XrayStore(appContext).load(), 0, 0, 0, false)
        val started = System.currentTimeMillis()
        _state.value = _state.value.copy(busy = true, lastAttemptMs = started, error = "")
        busy = true
        try {
            val result = XraySubscriptions.refresh(appContext, groups, yandexProxy)
            val now = System.currentTimeMillis()
            val success = successAt(result.cache, RayLibrary(), groups)
            _state.value = XrayRefreshState(
                busy = false,
                lastAttemptMs = now,
                lastSuccessMs = success,
                updatedSources = result.updatedSources,
                failedSources = result.failedSources,
                error = when {
                    result.updatedSources == 0 && result.cache.nodes.isEmpty() -> UiText.get(R.string.ui_net_rabochih_istochnikov)
                    result.updatedSources == 0 && result.failedSources > 0 -> UiText.get(R.string.ui_istochniki_ne_otvechayut)
                    else -> ""
                },
            )
            result
        } catch (t: Throwable) {
            _state.value = _state.value.copy(busy = false, failedSources = groups.size, error = UiText.get(R.string.ui_oshibka_obnovleniya_d6cc60))
            XrayRefreshResult(XrayStore(appContext).load(), 0, groups.size, 0, false)
        } finally {
            busy = false
        }
    }

    fun refreshRayBlocking(
        context: Context,
        settings: AppSettings,
        wifiNetwork: Boolean,
        force: Boolean = false,
        onlySubscriptionId: String? = null,
    ): RayRefreshOutcome = synchronized(runLock) {
        val appContext = context.applicationContext ?: context
        val store = XrayStore(appContext)
        if (FROZEN) {
            return@synchronized RayRefreshOutcome(
                XrayRefreshResult(store.load(), 0, 0, 0, false),
                store.loadLibrary(),
            )
        }
        val started = System.currentTimeMillis()
        _state.value = _state.value.copy(busy = true, lastAttemptMs = started, error = "")
        busy = true
        try {
            var cache = store.load()
            var library = store.loadLibrary()
            var updated = 0
            var failed = 0
            var parsed = 0
            if (onlySubscriptionId != null) {
                val sub = library.subscriptions.firstOrNull { it.id == onlySubscriptionId }
                val next = RayLibrarySync.refreshSubscriptions(
                    cache, library, HttpXrayFetcher, started, setOf(onlySubscriptionId),
                ) { sub -> rayFetchRequest(sub, settings) }
                cache = next.first
                library = next.second
                val refreshed = library.subscriptions.firstOrNull { it.id == onlySubscriptionId }
                if (refreshed != null && refreshed.error.isBlank()) {
                    updated = 1
                    parsed = refreshed.nodeCount
                } else {
                    failed = 1
                }
                store.save(cache)
                store.saveLibrary(library)
                val now = System.currentTimeMillis()
                _state.value = XrayRefreshState(
                    busy = false,
                    lastAttemptMs = now,
                    lastSuccessMs = successAt(cache, library, emptySet()),
                    updatedSources = updated,
                    failedSources = failed,
                    error = if (failed > 0) refreshed?.error.orEmpty().ifBlank { UiText.get(R.string.ui_istochnik_ne_otvechaet) } else "",
                )
                return@synchronized RayRefreshOutcome(
                    XrayRefreshResult(cache, updated, failed, parsed, updated > 0),
                    library,
                )
            }
            val manual = RayConfig.normalizeUserMode(settings.rayUserMode) == RayConfig.USER_MANUAL
            if (!manual) {
                val groups = RayNodePool.builtinGroups(settings, wifiNetwork)
                val active = RayNodePool.activeBuiltinGroup(settings, wifiNetwork)
                val due = force || cache.nodesFor(active).isEmpty() || groups.any { cache.stale(it, started) }
                if (due) {
                    val builtin = XraySubscriptions.refreshCache(cache, groups, settings.xrayYandexProxy, HttpXrayFetcher)
                    cache = builtin.cache
                    updated += builtin.updatedSources
                    failed += builtin.failedSources
                    parsed += builtin.parsedNodes
                }
            }
            val missing = library.subscriptions.filter { it.enabled }.filter { sub ->
                cache.nodesFor(XrayCatalog.GROUP_CUSTOM).none { it.source == sub.url }
            }.map { it.id }.toSet()
            val dueIds = RayNodePool.dueSubscriptionIds(library, started) + missing
            if (dueIds.isNotEmpty()) {
                val before = library.subscriptions.associate { it.id to it.error }
                val next = RayLibrarySync.refreshSubscriptions(
                    cache, library, HttpXrayFetcher, started, if (force) null else dueIds,
                ) { sub -> rayFetchRequest(sub, settings) }
                cache = next.first
                library = next.second
                library.subscriptions.filter { it.id in dueIds }.forEach { sub ->
                    if (sub.error.isBlank()) {
                        updated++
                        parsed += sub.nodeCount
                    } else if (before[sub.id] != sub.error || force) {
                        failed++
                    }
                }
            }
            cache = RayLibrarySync.syncLibrary(cache, library)
            store.save(cache)
            store.saveLibrary(library)
            val now = System.currentTimeMillis()
            val success = successAt(cache, library, RayNodePool.builtinGroups(settings, wifiNetwork))
            _state.value = XrayRefreshState(
                busy = false,
                lastAttemptMs = now,
                lastSuccessMs = success,
                updatedSources = updated,
                failedSources = failed,
                error = when {
                    updated == 0 && cache.nodes.isEmpty() -> UiText.get(R.string.ui_net_rabochih_istochnikov)
                    updated == 0 && failed > 0 -> UiText.get(R.string.ui_istochniki_ne_otvechayut)
                    else -> ""
                },
            )
            RayRefreshOutcome(XrayRefreshResult(cache, updated, failed, parsed, updated > 0), library)
        } catch (t: Throwable) {
            _state.value = _state.value.copy(busy = false, error = UiText.get(R.string.ui_oshibka_obnovleniya_d6cc60))
            val store2 = XrayStore(appContext)
            RayRefreshOutcome(XrayRefreshResult(store2.load(), 0, 1, 0, false), store2.loadLibrary())
        } finally {
            busy = false
        }
    }

    fun refreshAsync(
        context: Context,
        groups: Set<String>,
        yandexProxy: Boolean,
        onDone: ((XrayRefreshResult) -> Unit)? = null,
    ) {
        if (FROZEN || busy) {
            onDone?.invoke(XrayRefreshResult(XrayStore(context).load(), 0, 0, 0, false))
            return
        }
        thread(name = "framecraft-ray-subscriptions", isDaemon = true) {
            val result = refreshBlocking(context, groups, yandexProxy)
            onDone?.invoke(result)
        }
    }

    fun refreshRayAsync(
        context: Context,
        settings: AppSettings,
        wifiNetwork: Boolean,
        force: Boolean = true,
        onlySubscriptionId: String? = null,
        onDone: ((RayRefreshOutcome) -> Unit)? = null,
    ) {
        if (FROZEN || busy) {
            val store = XrayStore(context)
            onDone?.invoke(RayRefreshOutcome(XrayRefreshResult(store.load(), 0, 0, 0, false), store.loadLibrary()))
            return
        }
        thread(name = "framecraft-ray-subscriptions", isDaemon = true) {
            val outcome = refreshRayBlocking(context, settings, wifiNetwork, force, onlySubscriptionId)
            onDone?.invoke(outcome)
        }
    }

    fun ensureFresh(
        context: Context,
        groups: Set<String>,
        yandexProxy: Boolean,
        force: Boolean = false,
        blocking: Boolean,
        onDone: ((Boolean) -> Unit)? = null,
    ) {
        val cache = XrayStore(context).load()
        if (FROZEN) {
            onDone?.invoke(cache.nodes.any { it.group in groups })
            return
        }
        val now = System.currentTimeMillis()
        val stale = force || groups.any { cache.stale(it, now) }
        if (!stale) {
            onDone?.invoke(true)
            return
        }
        if (blocking) {
            val result = refreshBlocking(context, groups, yandexProxy)
            onDone?.invoke(result.cache.nodes.any { it.group in groups })
        } else {
            refreshAsync(context, groups, yandexProxy) { result ->
                onDone?.invoke(result.cache.nodes.any { it.group in groups })
            }
        }
    }

    fun applyAutoUpdate(context: Context, enabled: Boolean) {
        runCatching {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (FROZEN || !enabled) {
                scheduler.cancel(JOB_ID)
                return
            }
            val component = ComponentName(context.applicationContext ?: context, XrayRefreshJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            scheduler.schedule(info)
        }
    }
}
