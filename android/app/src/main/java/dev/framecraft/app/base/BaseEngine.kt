package dev.framecraft.app.base

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit

object BaseEngine {
    const val HOST = "127.0.0.1"
    const val PORT = 1080

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var worker: Thread? = null

    fun isRunning(): Boolean = running.get()

    fun start(context: Context, strategy: BaseStrategy, sni: String = "www.google.com"): Int {
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni)
        synchronized(lock) {
            if (running.get()) return -1
            running.set(true)
            val t = Thread({
                runCatching { DesyncProxy.jniStartProxy(args) }
                running.set(false)
            }, "desync-proxy")
            t.isDaemon = true
            worker = t
            t.start()
        }
        return 0
    }

    fun stop() {
        synchronized(lock) {
            running.set(false)
            runCatching { DesyncProxy.jniStopProxy() }
            worker?.join(3000)
            worker = null
        }
    }

    fun waitSocks(timeoutMs: Long = 4000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching {
                Socket().use { it.connect(InetSocketAddress(HOST, PORT), 300) }
                return true
            }
            Thread.sleep(120)
        }
        return false
    }

    fun pickStrategy(
        context: Context,
        probeHost: String,
        log: (String) -> Unit,
    ): String? {
        val strategies = BaseStrategies.candidates(context)
        if (strategies.isEmpty()) {
            log("BASE|стратегии не найдены")
            return null
        }
        for ((i, s) in strategies.withIndex()) {
            log("BASE|проверка ${i + 1}/${strategies.size}: ${s.label}")
            if (start(context, s, s.sni.ifBlank { probeHost }) != 0) {
                log("BASE|движок не поднялся")
                continue
            }
            val ok = waitSocks(2500) && probe(probeHost, 4000)
            stop()
            if (ok) {
                log("BASE|подходит ${s.label}")
                return s.id
            }
            Thread.sleep(150)
        }
        log("BASE|ни одна стратегия не прошла проверку")
        return null
    }

    fun smartPick(
        context: Context,
        probeHost: String,
        progress: (String) -> Unit = {},
    ): String? {
        val all = BaseStrategies.candidates(context)
        if (all.isEmpty()) {
            progress("BASE|стратегии не найдены")
            return null
        }
        val results = ArrayList<BaseProbeResult>()
        val deadline = System.currentTimeMillis() + 30_000L
        for ((pi, phase) in BaseSmartPicker.phases.withIndex()) {
            for (s in BaseSmartPicker.candidatesFor(all, phase)) {
                if (System.currentTimeMillis() > deadline) break
                progress("Умный подбор ${pi + 1}/3 · ${s.label}")
                val started = start(context, s, s.sni.ifBlank { probeHost }) == 0 && waitSocks(1500)
                val t0 = System.currentTimeMillis()
                val ok = started && probe(phase.host.ifBlank { probeHost }, 3000)
                val ms = System.currentTimeMillis() - t0
                stop()
                results += BaseProbeResult(s.id, pi, ok, ms)
                if (results.count { it.ok } >= 3) break
            }
            if (results.count { it.ok } >= 3) break
        }
        val best = BaseSmartPicker.rank(results)
        progress(if (best == null) "Умный подбор: ничего не подошло" else "Умный подбор: найдено")
        return best
    }

    fun probe(host: String, timeoutMs: Int): Boolean {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(HOST, PORT))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        return runCatching {
            val request = Request.Builder().url("https://$host/").head().build()
            client.newCall(request).execute().use { it.code in 200..499 }
        }.getOrDefault(false)
    }
}
