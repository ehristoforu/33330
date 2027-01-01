package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class BaseTestProfile(
    val id: String,
    val label: String,
    val hosts: List<String>,
)

data class BaseDomainResult(
    val domain: String,
    val ok: Boolean,
    val ms: Long,
    val bytes: Long = 0L,
    val pqOk: Boolean = false,
    val errorKind: String = "",
)

data class BaseStrategyTestResult(
    val strategyId: String,
    val strategyLabel: String,
    val profileId: String,
    val domains: List<BaseDomainResult>,
    val atMs: Long = System.currentTimeMillis(),
    val oob: Boolean = false,
) {
    val passed: Int get() = domains.count { it.ok }
    val total: Int get() = domains.size
    val ratio: Double get() = if (total == 0) 0.0 else passed.toDouble() / total.toDouble()
    val percent: Int get() = (ratio * 100.0).toInt()
    val avgMs: Long get() = if (domains.isEmpty()) 0L else domains.map { it.ms }.average().toLong()
    val ok: Boolean get() = total > 0 && passed == total
}

object BaseTestProfiles {
    const val MAX_CUSTOM = 20
    const val ID_QUICK = "quick"
    const val ID_YOUTUBE = "youtube"
    const val ID_FULL = "full"
    const val ID_CUSTOM = "custom"

    val QUICK = BaseTestProfile(
        ID_QUICK,
        UiText.get(R.string.ui_bystro_2),
        listOf("www.youtube.com", "redirector.googlevideo.com"),
    )

    val YOUTUBE = BaseTestProfile(
        ID_YOUTUBE,
        "YouTube (10)",
        listOf(
            "www.youtube.com",
            "m.youtube.com",
            "music.youtube.com",
            "youtubei.googleapis.com",
            "i.ytimg.com",
            "s.ytimg.com",
            "yt3.ggpht.com",
            "redirector.googlevideo.com",
            "manifest.googlevideo.com",
            "www.googleapis.com",
        ),
    )

    val FULL = BaseTestProfile(
        ID_FULL,
        UiText.get(R.string.ui_polnyy_14),
        YOUTUBE.hosts + listOf(
            "discord.com",
            "www.facebook.com",
            "www.instagram.com",
            "i.instagram.com",
        ),
    )

    val fixedProfiles = listOf(QUICK, YOUTUBE, FULL)

    fun normalizeHost(raw: String): String? {
        val host = raw.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')
            .trim('.')
        if (host.isEmpty() || host.length > 253 || host.contains(' ')) return null
        if (!host.contains('.') || host.any { it == '@' || it == '#' || it == '?' }) return null
        return host
    }

    fun custom(customHosts: List<String>): BaseTestProfile {
        val hosts = customHosts.mapNotNull { normalizeHost(it) }.distinct().take(MAX_CUSTOM)
        return BaseTestProfile(ID_CUSTOM, UiText.get(R.string.ui_svoy_cb374c, hosts.size), hosts)
    }

    fun resolve(id: String, customHosts: List<String>): BaseTestProfile = when (id) {
        ID_YOUTUBE -> YOUTUBE
        ID_FULL -> FULL
        ID_CUSTOM -> custom(customHosts).takeIf { it.hosts.isNotEmpty() } ?: QUICK
        else -> QUICK
    }

    fun label(id: String): String = when (id) {
        ID_YOUTUBE -> YOUTUBE.label
        ID_FULL -> FULL.label
        ID_CUSTOM -> UiText.get(R.string.ui_svoy)
        else -> QUICK.label
    }
}

object BaseStrategyTester {
    fun test(
        context: Context,
        strategy: BaseStrategy,
        profile: BaseTestProfile,
        timeoutMs: Int = 3500,
        onDomain: (BaseDomainResult) -> Unit = {},
    ): BaseStrategyTestResult {
        require(profile.hosts.isNotEmpty()) { "empty profile" }
        val hosts = profile.hosts.distinct().take(BaseTestProfiles.MAX_CUSTOM)
        val started = BaseEngine.start(context, strategy, strategy.sni.ifBlank { hosts.first() }) == 0 &&
            BaseEngine.waitSocks(2500)
        if (!started) {
            BaseEngine.stop()
            val failed = hosts.map { host ->
                BaseDomainResult(host, false, 0L, errorKind = "start")
            }
            failed.forEach(onDomain)
            return BaseStrategyTestResult(strategy.id, strategy.label, profile.id, failed)
        }
        val pool = Executors.newFixedThreadPool(minOf(4, hosts.size))
        val domains = try {
            val tasks = hosts.map { host ->
                Callable {
                    val t0 = System.currentTimeMillis()
                    val download = BaseProbe.download(
                        host = host,
                        minBytes = BaseProbe.DEFAULT_MIN_BYTES,
                        timeoutMs = timeoutMs,
                    )
                    val pq = if (download.ok) {
                        BaseProbe.pqTls(host = host, timeoutMs = timeoutMs, targetSize = BaseProbe.PQ_TLS_TARGET_SIZE)
                    } else {
                        null
                    }
                    val ok = download.ok && pq?.ok == true
                    val kind = when {
                        !download.ok -> download.errorKind.ifBlank { "probe_error" }
                        pq?.ok != true -> pq?.errorKind ?: "pq_failed"
                        else -> ""
                    }
                    BaseDomainResult(
                        domain = host,
                        ok = ok,
                        ms = System.currentTimeMillis() - t0,
                        bytes = download.bytes,
                        pqOk = pq?.ok == true,
                        errorKind = kind,
                    ).also(onDomain)
                }
            }
            val futures = pool.invokeAll(tasks, timeoutMs.toLong() * 2 + 1500L, TimeUnit.MILLISECONDS)
            futures.mapIndexed { index, future ->
                runCatching {
                    if (future.isCancelled) {
                        BaseDomainResult(hosts[index], false, 0L, errorKind = "timeout")
                    } else {
                        future.get(100, TimeUnit.MILLISECONDS)
                    }
                }.getOrElse {
                    BaseDomainResult(hosts[index], false, 0L, errorKind = "timeout")
                }
            }
        } finally {
            pool.shutdownNow()
            BaseEngine.stop()
        }
        val sorted = domains.sortedWith(compareByDescending<BaseDomainResult> { it.ok }.thenBy { it.ms })
        return BaseStrategyTestResult(
            strategyId = strategy.id,
            strategyLabel = strategy.label,
            profileId = profile.id,
            domains = sorted,
            oob = usesOob(strategy),
        )
    }

    fun testSequential(
        context: Context,
        strategies: List<BaseStrategy>,
        profile: BaseTestProfile,
        timeoutMs: Int = 3500,
        onProgress: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): List<BaseStrategyTestResult> {
        val out = ArrayList<BaseStrategyTestResult>()
        strategies.forEachIndexed { index, strategy ->
            if (isCancelled()) return@forEachIndexed
            onProgress(UiText.get(R.string.ui_proverka_ab3035, index + 1, strategies.size, strategy.label))
            out += test(context, strategy, profile, timeoutMs)
        }
        return rank(out)
    }

    fun rank(results: List<BaseStrategyTestResult>): List<BaseStrategyTestResult> =
        results.sortedWith(
            compareByDescending<BaseStrategyTestResult> { it.ratio }
                .thenBy { if (it.avgMs == 0L) Long.MAX_VALUE else it.avgMs }
                .thenBy { it.oob },
        )

    private fun usesOob(strategy: BaseStrategy): Boolean = strategy.args.any { token ->
        token == "--oob" || token == "--disoob" || token.startsWith("-o") || token.startsWith("-q")
    }

    fun scoreLabel(result: BaseStrategyTestResult?): String {
        if (result == null) return ""
        return UiText.get(R.string.ui_ms_b486b3, result.passed, result.total, result.percent, result.avgMs)
    }

    fun report(result: BaseStrategyTestResult): String = buildString {
        appendLine(UiText.get(R.string.ui_ms_21acb4, result.strategyLabel, result.passed, result.total, result.percent, result.avgMs))
        result.domains.forEach { d ->
            if (d.ok) {
                appendLine(UiText.get(R.string.ui_1_1_ms_b_pq_ok, d.domain, d.ms, d.bytes))
            } else {
                val why = BaseDiagnostics.errorLabel(d.errorKind.ifBlank { "probe_error" })
                appendLine(UiText.get(R.string.ui_0_1_ms, d.domain, d.ms, why))
            }
        }
    }.trimEnd()

    fun domainLine(d: BaseDomainResult): String = if (d.ok) {
        UiText.get(R.string.ui_1_1_ms, d.ms)
    } else {
        "0/1 · ${BaseDiagnostics.errorLabel(d.errorKind.ifBlank { "probe_error" })}"
    }
}
