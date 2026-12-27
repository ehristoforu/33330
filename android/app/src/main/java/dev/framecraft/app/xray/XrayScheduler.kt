package dev.framecraft.app.xray

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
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

object XrayScheduler {
    const val FROZEN = true
    private const val JOB_ID = 7311
    private const val PERIOD_MS = 6L * 3_600_000L

    private val runLock = Any()
    private val _state = MutableStateFlow(XrayRefreshState())
    val state: StateFlow<XrayRefreshState> = _state

    @Volatile
    private var busy = false

    fun activeGroup(mode: String, wifiNetwork: Boolean): String =
        XrayCatalog.groupForMode(mode, wifiNetwork)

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
            val successAt = result.cache.sources.filter { it.group in groups }.maxOfOrNull { it.lastOkMs } ?: 0L
            _state.value = XrayRefreshState(
                busy = false,
                lastAttemptMs = now,
                lastSuccessMs = successAt,
                updatedSources = result.updatedSources,
                failedSources = result.failedSources,
                error = when {
                    result.updatedSources == 0 && result.cache.nodes.isEmpty() -> "Нет доступных источников"
                    result.updatedSources == 0 && result.failedSources > 0 -> "Источники недоступны"
                    else -> ""
                },
            )
            result
        } catch (t: Throwable) {
            _state.value = _state.value.copy(busy = false, failedSources = groups.size, error = "Ошибка обновления")
            XrayRefreshResult(XrayStore(appContext).load(), 0, groups.size, 0, false)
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
        thread(name = "framecraft-xray-subscriptions", isDaemon = true) {
            val result = refreshBlocking(context, groups, yandexProxy)
            onDone?.invoke(result)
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
