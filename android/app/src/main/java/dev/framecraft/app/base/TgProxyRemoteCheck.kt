package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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

internal fun tgRemoteSourceUrl(settings: AppSettings): String =
    settings.tgRemoteSourceUrl.trim().ifBlank { TG_REMOTE_SOURCE_URL }

internal fun tgRemoteValidateSource(raw: String): String {
    val url = raw.trim()
    val allowed = url.startsWith("https://t.me/") || url.startsWith("https://telegram.me/")
    if (!allowed || url.any { it.isWhitespace() }) {
        throw IOException(UiText.get(R.string.ui_istochnik_dolzhen_byt_ssylkoy_https_t_me))
    }
    return url
}

internal fun tgRemoteRunCheck(
    io: TgRemoteIo,
    context: Context,
    settings: AppSettings,
    cache: TgRemoteCache,
    persist: (TgRemoteCache) -> Unit,
    updateCache: (TgRemoteCache) -> Unit,
    setState: (TgProxyRemote.State) -> Unit,
) {
    val proxies = cache.proxies
    val total = proxies.size
    val timeout = settings.tgRemoteTimeoutSec.coerceIn(3, 12)
    val concurrency = settings.tgRemoteConcurrency.coerceIn(1, 50)
    setState(
        TgProxyRemote.State(
            busy = true,
            stage = "check",
            message = UiText.get(R.string.ui_proverka_0, total),
            total = total,
            completed = 0,
            alive = proxies.count { it.alive },
        ),
    )
    CoreController.log(UiText.get(R.string.ui_tg_udalennyy_proverka_uzlov_taymaut_s_potokov, total, timeout, concurrency))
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
                    error = if (result.ok) "" else result.error.ifBlank { UiText.get(R.string.ui_ne_otvechaet) },
                    checkedAtMs = System.currentTimeMillis(),
                )
                if (!result.ok && errors.size < 3 && result.error.isNotBlank()) errors += result.error.take(80)
                val list = latest.proxies.toMutableList()
                list[index] = updated
                latest = latest.copy(proxies = list)
                persist(latest)
                updateCache(latest)
                completed++
                setState(
                    TgProxyRemote.State(
                        busy = true,
                        stage = "check",
                        message = UiText.get(R.string.ui_proverka_53ce24, completed, total),
                        total = total,
                        completed = completed,
                        alive = latest.proxies.count { it.alive },
                    ),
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
                error = UiText.get(R.string.ui_net_rezultata),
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
        UiText.get(R.string.ui_tg_udalennyy_provereno_zhivyh, total, alive) +
            best?.let { UiText.get(R.string.ui_luchshiy_ms, it) }.orEmpty() +
            if (errors.isNotEmpty()) UiText.get(R.string.ui_oshibki_4a3960, errors.joinToString(" | ")) else "",
    )
    setState(
        TgProxyRemote.State(
            busy = false,
            stage = "",
            message = UiText.get(R.string.ui_gotovo_iz, alive, total),
            total = total,
            completed = total,
            alive = alive,
        ),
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
