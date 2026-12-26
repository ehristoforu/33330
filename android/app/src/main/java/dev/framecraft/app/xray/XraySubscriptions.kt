package dev.framecraft.app.xray

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

interface XrayFetcher {
    fun fetch(url: String): XrayFetchResult?
}

object HttpXrayFetcher : XrayFetcher {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override fun fetch(url: String): XrayFetchResult? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FrameCraft/Xray")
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

    private fun tasksFor(group: String, yandexProxy: Boolean): List<Task> =
        XrayCatalog.urlsForGroup(group).map { url ->
            val wrapped = if (group == XrayCatalog.GROUP_LTE && yandexProxy) XrayCatalog.wrapYandexProxy(url) else url
            Task(url, group, if (wrapped == url) listOf(url) else listOf(wrapped, url))
        }

    private fun fetchTask(task: Task, fetcher: XrayFetcher): Attempt {
        for (candidate in task.candidates) {
            val fetched = runCatching { fetcher.fetch(candidate) }.getOrNull() ?: continue
            val parsed = runCatching { XrayLinks.parseSubscription(fetched.body) }.getOrNull().orEmpty()
            if (parsed.isNotEmpty()) return Attempt(task.sourceUrl, task.group, true, parsed, fetched.intervalHours)
        }
        return Attempt(task.sourceUrl, task.group, false)
    }

    fun refresh(
        context: Context,
        groups: Set<String>,
        yandexProxy: Boolean,
        fetcher: XrayFetcher = HttpXrayFetcher,
    ): XrayRefreshResult {
        val store = XrayStore(context)
        val old = store.load()
        val tasks = groups.filter { it == XrayCatalog.GROUP_WIFI || it == XrayCatalog.GROUP_LTE }
            .flatMap { tasksFor(it, yandexProxy) }
        if (tasks.isEmpty()) {
            return XrayRefreshResult(old, 0, 0, 0, false)
        }
        val poolSize = minOf(4, tasks.size)
        val pool = Executors.newFixedThreadPool(poolSize)
        val attempts = try {
            pool.invokeAll(tasks.map { task -> Callable { fetchTask(task, fetcher) } })
                .map { it.get() }
        } catch (_: Throwable) {
            emptyList()
        } finally {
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
                    mergedNodes += XrayNode(attempt.sourceUrl, attempt.group, fp, node.protocol, node.engine, node.configJson)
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
        if (attempts.isNotEmpty()) store.save(cache)
        return XrayRefreshResult(cache, updated, failed, parsedTotal, updated > 0)
    }
}
