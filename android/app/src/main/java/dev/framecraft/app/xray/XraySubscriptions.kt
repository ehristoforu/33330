package dev.framecraft.app.xray

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.ceil

interface XrayFetcher {
    fun fetch(url: String): XrayFetchResult?
}

object HttpXrayFetcher : XrayFetcher {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override fun fetch(url: String): XrayFetchResult? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FrameCraft/Ray")
            .header("Accept", "*/*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@use null
            val days = (response.header("profile-update-interval") ?: response.header("x-profile-update-interval"))
                ?.trim()?.toDoubleOrNull() ?: 0.0
            val hours = if (days > 0) maxOf(6, ceil(days * 24.0).toInt()).coerceAtMost(168) else 6
            XrayFetchResult(body, hours)
        }
    }.getOrNull()
}

object XraySubscriptions {
    internal const val MAX_PARALLEL_TASKS = 6
    internal const val DEFAULT_TOTAL_TIMEOUT_MS = 20_000L
    internal const val DEFAULT_CANDIDATE_TIMEOUT_MS = 8_000L

    private data class Task(
        val sourceUrl: String,
        val group: String,
        val candidates: List<String>,
    )

    private data class Attempt(
        val sourceUrl: String,
        val group: String,
        val success: Boolean,
        val nodes: List<XrayParsedNode> = emptyList(),
        val intervalHours: Int = 6,
    )

    private val fetchPool: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "framecraft-xray-fetch").apply { isDaemon = true }
    }

    private fun tasksFor(group: String, yandexProxy: Boolean): List<Task> =
        XrayCatalog.urlsForGroup(group).map { url ->
            val wrapped = if (group == XrayCatalog.GROUP_LTE && yandexProxy) XrayCatalog.wrapYandexProxy(url) else url
            Task(url, group, if (wrapped == url) listOf(url) else listOf(wrapped, url))
        }

    private fun fetchWithTimeout(fetcher: XrayFetcher, url: String, timeoutMs: Long): XrayFetchResult? {
        val future = fetchPool.submit(Callable { runCatching { fetcher.fetch(url) }.getOrNull() })
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            null
        } catch (_: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            null
        } catch (_: Throwable) {
            future.cancel(true)
            null
        }
    }

    private fun fetchTask(task: Task, fetcher: XrayFetcher, candidateTimeoutMs: Long): Attempt {
        for (candidate in task.candidates) {
            if (Thread.currentThread().isInterrupted) break
            val fetched = fetchWithTimeout(fetcher, candidate, candidateTimeoutMs) ?: continue
            val parsed = runCatching { XrayLinks.parseSubscription(fetched.body) }.getOrNull().orEmpty()
            if (parsed.isNotEmpty()) return Attempt(task.sourceUrl, task.group, true, parsed, fetched.intervalHours)
        }
        return Attempt(task.sourceUrl, task.group, false)
    }

    internal fun refreshCache(
        old: XrayCache,
        groups: Set<String>,
        yandexProxy: Boolean,
        fetcher: XrayFetcher,
        totalTimeoutMs: Long = DEFAULT_TOTAL_TIMEOUT_MS,
        candidateTimeoutMs: Long = DEFAULT_CANDIDATE_TIMEOUT_MS,
    ): XrayRefreshResult {
        val tasks = groups.filter { it == XrayCatalog.GROUP_WIFI || it == XrayCatalog.GROUP_LTE }
            .flatMap { tasksFor(it, yandexProxy) }
        if (tasks.isEmpty()) {
            return XrayRefreshResult(old, 0, 0, 0, false)
        }
        val pool = Executors.newFixedThreadPool(minOf(MAX_PARALLEL_TASKS, tasks.size)) { runnable ->
            Thread(runnable, "framecraft-xray-refresh").apply { isDaemon = true }
        }
        val futures = tasks.map { task -> pool.submit(Callable { fetchTask(task, fetcher, candidateTimeoutMs) }) }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMs)
        val attempts = ArrayList<Attempt>(tasks.size)
        var interrupted = false
        try {
            for (index in tasks.indices) {
                val task = tasks[index]
                val future = futures[index]
                var attempt: Attempt? = null
                if (interrupted) {
                    future.cancel(true)
                } else {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0L) {
                        future.cancel(true)
                    } else {
                        try {
                            attempt = future.get(remaining, TimeUnit.NANOSECONDS)
                        } catch (_: TimeoutException) {
                            future.cancel(true)
                        } catch (_: InterruptedException) {
                            future.cancel(true)
                            Thread.currentThread().interrupt()
                            interrupted = true
                        } catch (_: Throwable) {
                            attempt = null
                        }
                    }
                }
                attempts += attempt ?: Attempt(task.sourceUrl, task.group, false)
            }
        } finally {
            futures.forEach { future -> if (!future.isDone) future.cancel(true) }
            pool.shutdownNow()
        }
        val now = System.currentTimeMillis()
        val states = old.sources.associateBy { it.group to it.url }.toMutableMap()
        val mergedNodes = old.nodes.toMutableList()
        var updated = 0
        var failed = 0
        var parsedTotal = 0
        for (attempt in attempts) {
            val key = attempt.group to attempt.sourceUrl
            val previous = states[key]
            if (attempt.success) {
                mergedNodes.removeAll { it.source == attempt.sourceUrl && it.group == attempt.group }
                for (node in attempt.nodes) {
                    val fp = XrayCache.fingerprint(node.engine, node.configJson)
                    mergedNodes += XrayNode(attempt.sourceUrl, attempt.group, fp, node.protocol, node.engine, node.configJson, node.name)
                }
                states[key] = XraySourceState(
                    url = attempt.sourceUrl,
                    group = attempt.group,
                    lastAttemptMs = now,
                    lastOkMs = now,
                    intervalHours = attempt.intervalHours.coerceIn(6, 168),
                    nodeCount = attempt.nodes.size,
                )
                updated++
                parsedTotal += attempt.nodes.size
            } else {
                states[key] = XraySourceState(
                    url = attempt.sourceUrl,
                    group = attempt.group,
                    lastAttemptMs = now,
                    lastOkMs = previous?.lastOkMs ?: 0L,
                    intervalHours = previous?.intervalHours ?: 6,
                    nodeCount = previous?.nodeCount ?: 0,
                )
                failed++
            }
        }
        val deduped = mergedNodes.distinctBy { "${it.group}|${it.fingerprint}" }
        val cache = XrayCache(
            version = 1,
            sources = states.values.sortedWith(compareBy({ it.group }, { it.url })),
            nodes = deduped,
        )
        return XrayRefreshResult(cache, updated, failed, parsedTotal, updated > 0)
    }

    fun refresh(
        context: Context,
        groups: Set<String>,
        yandexProxy: Boolean,
        fetcher: XrayFetcher = HttpXrayFetcher,
    ): XrayRefreshResult {
        val store = XrayStore(context)
        val old = store.load()
        val result = refreshCache(old, groups, yandexProxy, fetcher)
        if (groups.any { it == XrayCatalog.GROUP_WIFI || it == XrayCatalog.GROUP_LTE }) {
            store.save(result.cache)
        }
        return result
    }
}
