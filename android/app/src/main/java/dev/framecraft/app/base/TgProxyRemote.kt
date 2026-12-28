package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.TG_REMOTE_SOURCE_URL
import dev.framecraft.app.data.TgRemoteCache
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import kotlin.concurrent.thread

object TgProxyRemote {
    data class State(
        val busy: Boolean = false,
        val stage: String = "",
        val message: String = "",
        val total: Int = 0,
        val completed: Int = 0,
        val alive: Int = 0,
        val error: String = "",
    )

    private data class SourceOutcome(
        val proxies: List<dev.framecraft.app.data.TgRemoteProxy>,
        val updatedText: String,
        val error: String,
    )

    private val lock = Any()
    private val io = TgRemoteIo()
    private var worker: Thread? = null
    @Volatile private var lastAutoAttemptAt = 0L
    @Volatile private var lastAutoSource = ""

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile var cacheListener: ((TgRemoteCache) -> Unit)? = null

    fun isBusy(): Boolean = synchronized(lock) { worker?.isAlive == true }

    fun refresh(context: Context, settings: AppSettings, cache: TgRemoteCache, fetch: Boolean, check: Boolean): Boolean {
        lastAutoSource = sourceUrl(settings)
        lastAutoAttemptAt = System.currentTimeMillis()
        return start(context, settings, cache, fetch, check)
    }

    fun autoRefresh(context: Context, settings: AppSettings, cache: TgRemoteCache): Boolean {
        val now = System.currentTimeMillis()
        val source = sourceUrl(settings)
        if (!settings.tgRemoteAutoRefresh) return false
        val fetched = cache.fetchedAtMs.takeIf { cache.sourceUrl == source } ?: 0L
        val ttl = settings.tgRemoteIntervalMin.coerceIn(5, 240) * 60_000L
        if (fetched > 0L && now - fetched < ttl) return false
        if (source == lastAutoSource && now - lastAutoAttemptAt < 60_000L) return false
        lastAutoSource = source
        lastAutoAttemptAt = now
        return start(context, settings, cache, fetch = true, check = settings.tgRemoteAutoCheck)
    }

    fun cancel() {
        if (!isBusy()) return
        io.cancel()
        _state.value = _state.value.copy(message = "Остановка…")
    }

    private fun start(context: Context, settings: AppSettings, cache: TgRemoteCache, fetch: Boolean, check: Boolean): Boolean {
        synchronized(lock) {
            if (worker?.isAlive == true) return false
            io.reset()
            val app = context.applicationContext ?: context
            _state.value = State(
                busy = true,
                stage = if (fetch) "fetch" else "check",
                message = if (fetch) "Загрузка сообщения…" else "Подготовка проверки…",
                total = cache.proxies.size,
                alive = cache.proxies.count { it.alive },
            )
            val t = thread(name = "tg-remote-worker", isDaemon = true) {
                try {
                    runRefresh(app, settings, cache, fetch, check)
                } finally {
                    synchronized(lock) { worker = null }
                }
            }
            worker = t
            t.start()
            return true
        }
    }

    private fun sourceUrl(settings: AppSettings): String =
        settings.tgRemoteSourceUrl.trim().ifBlank { TG_REMOTE_SOURCE_URL }

    private fun validateSource(raw: String): String {
        val url = raw.trim()
        val allowed = url.startsWith("https://t.me/") || url.startsWith("https://telegram.me/")
        if (!allowed || url.any { it.isWhitespace() }) {
            throw IOException("Источник должен быть ссылкой https://t.me/…")
        }
        return url
    }

    private fun runRefresh(context: Context, settings: AppSettings, initial: TgRemoteCache, fetch: Boolean, check: Boolean) {
        var cache = initial
        fun persist(next: TgRemoteCache) {
            cache = next
            cacheListener?.invoke(next)
        }
        try {
            if (fetch || cache.proxies.isEmpty()) {
                val url = validateSource(sourceUrl(settings))
                _state.value = State(
                    busy = true,
                    stage = "fetch",
                    message = "Загрузка источников…",
                    total = cache.proxies.size,
                    alive = cache.proxies.count { it.alive },
                )
                val extras = (TgRemoteParser.defaultExtraUrls() + TgRemoteParser.customSourceUrls(settings.tgRemoteExtraSources))
                    .distinct()
                CoreController.log("[tg] удалённый: загрузка сообщения и источников: ${1 + extras.size}")
                val sources = listOf<Pair<String, Boolean>>(url to true) + extras.map { it to false }
                val results = arrayOfNulls<SourceOutcome>(sources.size)
                val workers = sources.mapIndexed { index, (source, primary) ->
                    thread(name = "tg-fetch-$index", isDaemon = true, start = false) {
                        try {
                            if (primary) {
                                var firstError = ""
                                for (candidate in TgRemoteParser.fallbackUrls(source)) {
                                    io.checkCancelled()
                                    try {
                                        val html = io.fetchHtml(candidate, connectMs = 4_000, readMs = 7_000)
                                        val parsed = TgRemoteParser.parseHtml(html)
                                        if (parsed.proxies.isNotEmpty()) {
                                            results[index] = SourceOutcome(parsed.proxies, parsed.updatedText, "")
                                            return@thread
                                        }
                                        if (firstError.isBlank()) firstError = "В сообщении не найдены MTProto-узлы"
                                    } catch (cancel: TgRemoteCancelled) {
                                        throw cancel
                                    } catch (t: Throwable) {
                                        if (io.isCancelled()) throw TgRemoteCancelled()
                                        if (firstError.isBlank()) firstError = t.message ?: t.javaClass.simpleName
                                    }
                                }
                                results[index] = SourceOutcome(emptyList(), "", firstError.ifBlank { "Сообщение не загрузилось" })
                            } else {
                                var firstError = ""
                                var found: List<dev.framecraft.app.data.TgRemoteProxy> = emptyList()
                                for (candidate in TgRemoteParser.mirrorUrls(source)) {
                                    io.checkCancelled()
                                    try {
                                        val text = io.fetchHtml(candidate, connectMs = 3_500, readMs = 6_000)
                                        val parsed = TgRemoteParser.parseProxies(text)
                                        if (parsed.isNotEmpty()) {
                                            found = parsed
                                            break
                                        }
                                        if (firstError.isBlank()) firstError = "узлы не найдены"
                                    } catch (cancel: TgRemoteCancelled) {
                                        throw cancel
                                    } catch (t: Throwable) {
                                        if (io.isCancelled()) throw TgRemoteCancelled()
                                        if (firstError.isBlank()) firstError = t.message ?: t.javaClass.simpleName
                                    }
                                }
                                results[index] = SourceOutcome(found, "", if (found.isEmpty()) firstError.ifBlank { "узлы не найдены" } else "")
                            }
                        } catch (_: TgRemoteCancelled) {
                        } catch (t: Throwable) {
                            results[index] = SourceOutcome(emptyList(), "", t.message ?: t.javaClass.simpleName)
                        }
                    }
                }
                workers.forEach { it.start() }
                workers.forEach { runCatching { it.join() } }
                io.checkCancelled()
                val parsedProxies = LinkedHashMap<String, dev.framecraft.app.data.TgRemoteProxy>()
                var updatedText = ""
                var firstError = ""
                var okSources = 0
                sources.forEachIndexed { index, (source, primary) ->
                    val outcome = results[index] ?: SourceOutcome(emptyList(), "", "источник не ответил")
                    if (primary) {
                        if (outcome.proxies.isNotEmpty()) {
                            if (outcome.updatedText.isNotBlank()) updatedText = outcome.updatedText
                            outcome.proxies.forEach { parsedProxies.putIfAbsent(it.key, it) }
                            okSources++
                        } else {
                            if (firstError.isBlank()) firstError = outcome.error
                            CoreController.log("[tg] удалённый: сообщение не загрузилось, используются дополнительные источники")
                        }
                    } else {
                        val host = runCatching { java.net.URI(source).host }.getOrNull().orEmpty().ifBlank { "источник" }
                        if (outcome.proxies.isNotEmpty()) {
                            outcome.proxies.forEach { parsedProxies.putIfAbsent(it.key, it) }
                            okSources++
                            CoreController.log("[tg] удалённый: $host — ${outcome.proxies.size} узлов")
                        } else {
                            val reason = outcome.error.take(80)
                            CoreController.log("[tg] удалённый: $host пропущен ($reason)")
                        }
                    }
                }
                if (parsedProxies.isEmpty() || okSources == 0) {
                    throw IOException(firstError.ifBlank { "Не удалось получить узлы ни из одного источника" })
                }
                val previous = cache.proxies.associateBy { it.key }
                val merged = parsedProxies.values.map { proxy ->
                    previous[proxy.key]?.let { old ->
                        proxy.copy(
                            alive = old.alive,
                            pingMs = old.pingMs,
                            error = old.error,
                            checkedAtMs = old.checkedAtMs,
                            country = old.country,
                        )
                    } ?: proxy
                }
                val now = System.currentTimeMillis()
                persist(
                    cache.copy(
                        sourceUrl = url,
                        proxies = merged,
                        fetchedAtMs = now,
                        updatedText = updatedText,
                        lastError = "",
                    ),
                )
                val updated = updatedText.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                CoreController.log("[tg] удалённый: источников ${okSources}/${1 + extras.size}, найдено MTProto ${merged.size}$updated")
                if (!check) {
                    _state.value = State(
                        busy = false,
                        message = "Получено узлов: ${merged.size}",
                        total = merged.size,
                        completed = merged.size,
                        alive = merged.count { it.alive },
                    )
                    return
                }
            }
            io.checkCancelled()
            if (!check || cache.proxies.isEmpty()) {
                _state.value = State(
                    busy = false,
                    message = if (cache.proxies.isEmpty()) "Список пуст" else "Готово",
                    total = cache.proxies.size,
                    completed = cache.proxies.size,
                    alive = cache.proxies.count { it.alive },
                )
                return
            }
            runCheck(context, settings, cache, { persist(it) }) { next -> cache = next }
        } catch (_: TgRemoteCancelled) {
            CoreController.log("[tg] удалённый: проверка отменена")
            _state.value = _state.value.copy(busy = false, stage = "", message = "Отменено", error = "")
        } catch (t: Throwable) {
            if (io.isCancelled()) {
                CoreController.log("[tg] удалённый: проверка отменена")
                _state.value = _state.value.copy(busy = false, stage = "", message = "Отменено", error = "")
                return
            }
            val msg = t.message?.trim()?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            val failed = cache.copy(sourceUrl = cache.sourceUrl.ifBlank { sourceUrl(settings) }, lastError = msg)
            persist(failed)
            CoreController.log("[tg] удалённый: ошибка: $msg")
            _state.value = State(
                busy = false,
                stage = "",
                message = "Ошибка: $msg",
                total = failed.proxies.size,
                completed = failed.proxies.count { it.checked },
                alive = failed.proxies.count { it.alive },
                error = msg,
            )
        }
    }

    private fun runCheck(
        context: Context,
        settings: AppSettings,
        cache: TgRemoteCache,
        persist: (TgRemoteCache) -> Unit,
        updateCache: (TgRemoteCache) -> Unit,
    ) {
        val proxies = cache.proxies
        val total = proxies.size
        val timeout = settings.tgRemoteTimeoutSec.coerceIn(3, 12)
        val concurrency = settings.tgRemoteConcurrency.coerceIn(1, 50)
        _state.value = State(
            busy = true,
            stage = "check",
            message = "Проверка 0/$total",
            total = total,
            completed = 0,
            alive = proxies.count { it.alive },
        )
        CoreController.log("[tg] удалённый: проверка $total узлов · таймаут $timeout с · потоков $concurrency")
        var completed = 0
        var latest = cache
        val seen = HashSet<Int>()
        val errors = ArrayList<String>()
        io.runChecker(context, proxies, timeout, concurrency) { result ->
            io.checkCancelled()
            val index = result.index
            if (index in proxies.indices && seen.add(index)) {
                val old = latest.proxies.getOrNull(index)
                if (old != null) {
                    val updated = old.copy(
                        alive = result.ok,
                        pingMs = if (result.ok) result.pingMs else 0L,
                        error = if (result.ok) "" else result.error.ifBlank { "не отвечает" },
                        checkedAtMs = System.currentTimeMillis(),
                    )
                    if (!result.ok && errors.size < 3 && result.error.isNotBlank()) errors += result.error.take(80)
                    val list = latest.proxies.toMutableList()
                    list[index] = updated
                    latest = latest.copy(proxies = list)
                    persist(latest)
                    updateCache(latest)
                    completed++
                    _state.value = State(
                        busy = true,
                        stage = "check",
                        message = "Проверка $completed/$total",
                        total = total,
                        completed = completed,
                        alive = latest.proxies.count { it.alive },
                    )
                }
            }
        }
        val now = System.currentTimeMillis()
        if (seen.size < total) {
            val list = latest.proxies.toMutableList()
            var changed = false
            for (i in proxies.indices) {
                if (i in seen) continue
                val old = list.getOrNull(i) ?: continue
                list[i] = old.copy(
                    alive = false,
                    pingMs = 0L,
                    error = "нет результата",
                    checkedAtMs = now,
                )
                changed = true
                completed++
            }
            if (changed) {
                latest = latest.copy(proxies = list)
                persist(latest)
                updateCache(latest)
            }
        }
        latest = enrichCountries(io, latest, updateCache) { next ->
            latest = next
            persist(next)
            updateCache(next)
        }
        val alive = latest.proxies.count { it.alive }
        val best = latest.proxies.filter { it.alive }.minOfOrNull { it.pingMs }
        val done = latest.copy(checkedAtMs = System.currentTimeMillis(), lastError = "")
        persist(done)
        updateCache(done)
        CoreController.log(
            "[tg] удалённый: проверено $total, живых $alive" +
                best?.let { " · лучший $it мс" }.orEmpty() +
                if (errors.isNotEmpty()) " · ошибки: ${errors.joinToString(" | ")}" else "",
        )
        _state.value = State(
            busy = false,
            stage = "",
            message = "Готово: $alive из $total",
            total = total,
            completed = total,
            alive = alive,
        )
    }

    private fun enrichCountries(
        io: TgRemoteIo,
        cache: TgRemoteCache,
        updateCache: (TgRemoteCache) -> Unit,
        persist: (TgRemoteCache) -> Unit,
    ): TgRemoteCache {
        val pending = cache.proxies.withIndex().filter { it.value.alive && it.value.country.isBlank() }
        if (pending.isEmpty()) return cache
        val found = java.util.concurrent.ConcurrentHashMap<Int, String>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(8, pending.size)) { r ->
            Thread(r, "tg-geo").apply { isDaemon = true }
        }
        try {
            val tasks = pending.map { (index, proxy) ->
                pool.submit {
                    val code = runCatching { io.fetchCountry(proxy.server) }.getOrDefault("")
                    if (code.isNotBlank()) found[index] = code
                }
            }
            tasks.forEach { runCatching { it.get(8, java.util.concurrent.TimeUnit.SECONDS) } }
        } finally {
            pool.shutdownNow()
        }
        if (found.isEmpty()) return cache
        val list = cache.proxies.toMutableList()
        for ((index, code) in found) {
            val old = list.getOrNull(index) ?: continue
            if (old.alive && old.country.isBlank()) list[index] = old.copy(country = code)
        }
        val next = cache.copy(proxies = list)
        updateCache(next)
        persist(next)
        return next
    }
}
