package dev.unitt.app.tor

import IPtProxy.Controller
import IPtProxy.IPtProxy
import IPtProxy.OnTransportEvents
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import dev.unitt.app.data.AppConfig
import dev.unitt.app.data.Profile
import dev.unitt.app.tunnel.CoreController
import org.torproject.jni.TorService
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tor + pluggable transports (IPtProxy) как в Orbot: Snowflake по умолчанию,
 * obfs4, meek_lite, пользовательские мосты. Ядро (tun2socks) ходит в Tor SOCKS,
 * DNS — в Tor DNSPort.
 */
object TorEngine {
    /** Порт по умолчанию; реальный берётся из TorService после старта. */
    const val SOCKS_PORT = 9050
    const val DNS_PORT = 5353

    @Volatile var socksPort: Int = SOCKS_PORT
        private set
    @Volatile var dnsPort: Int = DNS_PORT
        private set

    /** Полный адрес слушателя Tor: он может быть и IPv6, не только 127.0.0.1. */
    @Volatile var socksAddr: String = "127.0.0.1:$SOCKS_PORT"
        private set
    @Volatile var dnsAddr: String = "127.0.0.1:$DNS_PORT"
        private set

    @Volatile private var controller: Controller? = null
    @Volatile private var bound = false
    @Volatile private var torService: TorService? = null
    private var conn: ServiceConnection? = null
    private var statusReceiver: android.content.BroadcastReceiver? = null

    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    class TorCancelled : Exception("подключение отменено")
    class TorStalled(message: String) : Exception(message)

    fun start(
        ctx: Context,
        p: Profile,
        cfg: AppConfig,
        stallTimeoutSec: Int = 0,
        spec: TorSpec? = null,
    ): Result<Unit> = runCatching {
        cancelled = false
        resetAddrs()
        val s = spec ?: TorPlanner.build(ctx, cfg, p)
        CoreController.log("[tor] попытка: ${s.label} · мостов ${s.bridges.size} · ${s.source}")
        startAttempt(ctx, s, p, stallTimeoutSec)
    }

    private fun resetAddrs() {
        socksPort = SOCKS_PORT
        dnsPort = DNS_PORT
        socksAddr = "127.0.0.1:$SOCKS_PORT"
        dnsAddr = "127.0.0.1:$DNS_PORT"
    }

    private fun checkCancel() {
        if (cancelled) throw TorCancelled()
    }

    /** Останавливает TorService и отпускает control-соединение между попытками. */
    fun hardStop(ctx: Context) {
        cancelled = true
        runCatching { controller?.stop(IPtProxy.Snowflake) }
        runCatching { controller?.stop(IPtProxy.Obfs4) }
        runCatching { controller?.stop(IPtProxy.MeekLite) }
        runCatching { controller?.stop(IPtProxy.Webtunnel) }
        conn?.let { runCatching { ctx.unbindService(it) } }
        conn = null
        bound = false
        torService = null
        runCatching { ctx.stopService(Intent(ctx, TorService::class.java)) }
        val end = System.currentTimeMillis() + 3000
        while (torService != null && System.currentTimeMillis() < end) Thread.sleep(100)
        resetAddrs()
    }

    private fun startAttempt(ctx: Context, spec: TorSpec, p: Profile, stallTimeoutSec: Int) {
        var ptPort = 0
        val plugin = spec.plugin
        if (plugin != null) {
            val c = controllerOnce(ctx) ?: throw IllegalStateException(
                "IPtProxy не инициализировался (${ptVersions()})${goLogTail()}",
            )
            runCatching { c.stop(plugin) }
            if (plugin == IPtProxy.Snowflake) configureSnowflake(c, spec)
            c.start(plugin, null)
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                checkCancel()
                val port = c.port(plugin)
                if (port in 1..65535) {
                    ptPort = port.toInt()
                    break
                }
                Thread.sleep(200)
            }
            if (ptPort == 0) throw IllegalStateException("Транспорт ${spec.pluginKey} не открыл порт${goLogTail()}")
            CoreController.log("[tor] транспорт ${spec.pluginKey} на 127.0.0.1:$ptPort")
        }

        writeTorrc(ctx, spec, p, ptPort)
        bindTor(ctx)
        val svc = torService ?: throw IllegalStateException("TorService недоступен")
        waitTorSocks(svc)
        waitBootstrap(svc, stallTimeoutSec)
        waitTorReady()
        refreshDnsPort(svc)
        CoreController.log("[tor] SOCKS $socksAddr готов")
    }

    private fun configureSnowflake(c: Controller, spec: TorSpec) {
        val raw = spec.bridges.mapNotNull { TorBridges.parse(it) }.firstOrNull()
        val ice = raw?.raw?.let { bridgeIce(it) }.orEmpty()
        if (spec.amp) {
            c.snowflakeBrokerUrl = TorBridges.AMP_BROKER
            c.snowflakeFrontDomains = TorBridges.AMP_FRONTS.joinToString(",")
            c.snowflakeAmpCacheUrl = TorBridges.AMP_CACHE
        } else {
            c.snowflakeBrokerUrl = raw?.url?.takeIf { it.isNotBlank() } ?: TorBridges.AMP_BROKER
            c.snowflakeFrontDomains = raw?.fronts?.joinToString(",").orEmpty()
            c.snowflakeAmpCacheUrl = ""
        }
        c.snowflakeIceServers = ice
        c.snowflakeSqsUrl = ""
        c.snowflakeSqsCreds = ""
        CoreController.log(
            "[tor] Snowflake: broker=${c.snowflakeBrokerUrl} fronts=${c.snowflakeFrontDomains}" +
                if (spec.amp) " AMP=${c.snowflakeAmpCacheUrl}" else "",
        )
    }

    private fun writeTorrc(ctx: Context, spec: TorSpec, p: Profile, ptPort: Int) {
        val torrc = buildString {
            appendLine("AvoidDiskWrites 1")
            appendLine("SocksPort auto")
            appendLine("DNSPort $DNS_PORT")
            appendLine("SafeSocks 0")
            appendLine("TestSocks 0")
            appendLine("VirtualAddrNetwork 10.192.0.0/10")
            appendLine("AutomapHostsOnResolve 1")
            appendLine("CircuitPadding 1")
            appendLine("DormantClientTimeout 10 minutes")
            appendLine("DormantCanceledByStartup 1")
            appendLine("DisableNetwork 0")
            appendLine("DataDirectory ${File(ctx.filesDir, "tor").absolutePath}")
            if (spec.plugin != null) {
                appendLine("UseBridges 1")
                if (ptPort > 0) appendLine("ClientTransportPlugin ${spec.pluginKey} socks5 127.0.0.1:$ptPort")
                spec.bridges.forEach { appendLine("Bridge $it") }
            } else {
                appendLine("UseBridges 0")
            }
            val exit = p.torExit.trim().lowercase()
            if (exit.length == 2) {
                appendLine("ExitNodes {$exit}")
                appendLine("StrictNodes 1")
            }
        }
        val defaults = runCatching { TorService.getDefaultsTorrc(ctx).readText() }.getOrDefault("")
        TorService.getTorrc(ctx).writeText(defaults + "\n" + torrc + "\n")
        CoreController.log("[tor] torrc записан, запускаю TorService")
    }

    private fun bridgeIce(line: String): String =
        line.split(Regex("\\s+")).firstOrNull { it.startsWith("ice=") }?.substringAfter('=') ?: ""

    /** Общий IPtProxy.Controller: Moat и Tor обязаны использовать один экземпляр. */
    internal fun sharedController(ctx: Context): Controller? = controllerOnce(ctx)

    /** Реальный SocksPort и статусы Tor приходят из control-соединения TorService. */
    private fun waitTorSocks(svc: TorService) {
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val raw = runCatching { svc.getInfo("net/listeners/socks") }.getOrNull().orEmpty()
            val addr = listenerAddr(raw)
            val port = runCatching { svc.socksPort }.getOrDefault(0)
            if (addr != null) {
                socksAddr = addr
                socksPort = addr.substringAfterLast(':').toIntOrNull() ?: port
                dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает SOCKS на $addr")
                return
            }
            if (port > 0) {
                socksPort = port
                dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает SOCKS на порту $port")
                return
            }
            Thread.sleep(500)
        }
        throw IllegalStateException("Tor не открыл SocksPort${goLogTail()}")
    }

    /** Первый адрес из net/listeners: `"127.0.0.1:9050"` или `"[::1]:9050"`. */
    private fun listenerAddr(raw: String): String? {
        val first = raw.trim().removeSurrounding("\"").split(" ").firstOrNull()?.trim('\"') ?: return null
        if (first.isBlank() || !first.contains(':')) return null
        return first
    }

    /** DNSPort мог не подняться: если слушателя нет, ядро уйдёт в DNS через SOCKS. */
    private fun refreshDnsPort(svc: TorService) {
        val raw = runCatching { svc.getInfo("net/listeners/dns") }.getOrNull().orEmpty()
        val addr = listenerAddr(raw)
        if (addr != null) {
            dnsAddr = addr
            dnsPort = addr.substringAfterLast(':').toIntOrNull() ?: DNS_PORT
            dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает DNS на $addr")
        } else {
            dev.unitt.app.tunnel.CoreController.log("[tor] DNSPort не поднят, DNS через SOCKS")
        }
    }

    /**
     * Bootstrap 100% ещё не значит, что SOCKS принимает соединения: в первом
     * прогоне запросы к 127.0.0.1:9050 падали по таймауту, Android получал
     * SERVFAIL и браузер потом не мог разрешить имя. Ждём реального CONNECT.
     */
    private fun waitTorReady() {
        val end = System.currentTimeMillis() + 180_000
        var attempt = 0
        while (System.currentTimeMillis() < end) {
            checkCancel()
            attempt++
            val err = probeTor()
            if (err == null) {
                dev.unitt.app.tunnel.CoreController.log("[tor] SOCKS готов (попытка $attempt)")
                return
            }
            if (attempt <= 5 || attempt % 10 == 0) {
                dev.unitt.app.tunnel.CoreController.log("[tor] SOCKS пока не готов (попытка $attempt): $err")
            }
            Thread.sleep(2000)
        }
        throw IllegalStateException("Tor не принимает SOCKS через 180 с${goLogTail()}")
    }

    /** null = Tor реально проксирует, иначе текст ошибки. */
    /** null = Tor проксирует, иначе текст ошибки. Используется watchdog-ом. */
    fun probe(): String? = probeTor()

    private fun probeTor(): String? {
        var s: java.net.Socket? = null
        return try {
            s = java.net.Socket()
            s.connect(java.net.InetSocketAddress("127.0.0.1", socksPort), 5000)
            s.soTimeout = 20000
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val g = ByteArray(2)
            if (inp.read(g) != 2 || g[0] != 5.toByte() || g[1] != 0.toByte()) return "нет приветствия"
            out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0, 80))
            out.flush()
            val rep = ByteArray(10)
            var got = 0
            while (got < 10) {
                val n = inp.read(rep, got, 10 - got)
                if (n <= 0) return "нет ответа"
                got += n
            }
            if (rep[1] != 0.toByte()) "CONNECT rep=${rep[1]}" else null
        } catch (e: Exception) {
            e.message ?: "ошибка"
        } finally {
            runCatching { s?.close() }
        }
    }

    private fun waitBootstrap(svc: TorService, stallTimeoutSec: Int) {
        val end = System.currentTimeMillis() + 15 * 60_000
        var lastPct = -1
        var lastChange = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val phase = runCatching { svc.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty()
            val pct = Regex("PROGRESS=(\\d+)").find(phase)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            if (pct != lastPct && pct >= 0) {
                lastPct = pct
                lastChange = System.currentTimeMillis()
                CoreController.setTorProgress(pct)
                dev.unitt.app.tor.TorRouter.onProgress(pct)
                // Только десятые проценты и 100, чтобы не спамить лог.
                if (pct == 100 || (pct >= 10 && pct % 10 == 0)) CoreController.log("[tor] bootstrap $pct%")
            }
            if (pct >= 100) return
            val stalledSec = (System.currentTimeMillis() - lastChange) / 1000
            if (stallTimeoutSec > 0 && stalledSec >= stallTimeoutSec) {
                throw TorStalled("застой bootstrap на $lastPct% дольше $stallTimeoutSec с")
            }
            if (stalledSec == 45L) {
                CoreController.log("[tor] bootstrap стоит на $lastPct% — мост не отвечает")
            }
            Thread.sleep(1500)
        }
        throw IllegalStateException("Tor не загрузился (bootstrap $lastPct%)${goLogTail()}")
    }

    /**
     * IPtProxy.newController возвращает null, когда Go-сторона не смогла создать
     * Controller (каталог, лог-файл, инициализация транспортов). Публичный
     * конструктор в этом случае получает NULL_REFNUM и падает в trackGoRef.
     * Перебираем каталоги и режим логов, чтобы найти рабочий вариант.
     */
    /**
     * Один Controller на процесс, как в Orbot. Повторный NewController после
     * stop() возвращает nil: глобальное состояние транспортов уже инициализировано.
     */
    private fun controllerOnce(ctx: Context): Controller? {
        controller?.let { return it }
        synchronized(this) {
            controller?.let { return it }
            val c = newController(ctx) ?: return null
            controller = c
            return c
        }
    }

    private fun newController(ctx: Context): Controller? {
        val events = object : OnTransportEvents {
            override fun connected(name: String?) {}
            override fun error(name: String?, error: Exception?) {}
            override fun stopped(name: String?, error: Exception?) {}
        }
        for (base in listOf(ctx.filesDir, ctx.noBackupFilesDir, ctx.cacheDir)) {
            val dir = File(base, "iptproxy").apply { mkdirs() }
            for (logging in listOf(false, true)) {
                val c = runCatching {
                    IPtProxy.newController(dir.absolutePath, true, logging, "INFO", events)
                }.getOrNull()
                if (c != null) {
                    dev.unitt.app.tunnel.CoreController.log("[tor] PT init: ${dir.absolutePath}, logging=$logging")
                    return c
                }
            }
        }
        return null
    }

    private fun ptVersions(): String = runCatching {
        "lyrebird ${IPtProxy.lyrebirdVersion()}, snowflake ${IPtProxy.snowflakeVersion()}"
    }.getOrElse { "IPtProxy не загрузился: ${it.message}" }

    /** Хвост Go-лога (gomobile пишет в logcat с тегом GoLog/IPtProxy). */
    private fun goLogTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-s", "GoLog:V", "IPtProxy:V"))
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
        p.inputStream.bufferedReader().readText().trim().takeLast(1200).let { if (it.isEmpty()) "" else "\n$it" }
    }.getOrDefault("")

    private fun bindTor(ctx: Context) {
        if (bound) return
        registerTorStatus(ctx)
        val latch = CountDownLatch(1)
        val sc = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val svc = (binder as? TorService.LocalBinder)?.getService()
                if (svc == null) {
                    dev.unitt.app.tunnel.CoreController.log(
                        "[tor] binder ${binder?.javaClass?.name} не LocalBinder",
                    )
                    latch.countDown()
                    return
                }
                torService = svc
                Thread {
                    runCatching {
                        val end = System.currentTimeMillis() + 60_000
                        while (svc.torControlConnection == null && System.currentTimeMillis() < end) {
                            Thread.sleep(300)
                        }
                    }
                    latch.countDown()
                }.start()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                bound = false
                torService = null
            }
        }
        ctx.bindService(Intent(ctx, TorService::class.java), sc, Context.BIND_AUTO_CREATE)
        conn = sc
        if (!latch.await(60, TimeUnit.SECONDS)) {
            throw IllegalStateException("TorService не подключился за 60 с")
        }
        if (torService == null) throw IllegalStateException("TorService вернул не локальный binder")
        bound = true
        dev.unitt.app.tunnel.CoreController.log("[tor] TorService подключён")
    }

    /** Статусы и ошибки TorService транслируются в лог приложения. */
    private fun registerTorStatus(ctx: Context) {
        if (statusReceiver != null) return
        runCatching { TorService.setBroadcastPackageName(ctx.packageName) }
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == TorService.ACTION_ERROR) {
                    val msg = intent.getStringExtra("android.intent.extra.TEXT") ?: return
                    dev.unitt.app.tunnel.CoreController.log("[ERR] Tor: $msg")
                    return
                }
                val status = intent?.getStringExtra(TorService.EXTRA_STATUS) ?: return
                dev.unitt.app.tunnel.CoreController.log("[tor] статус: $status")
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                ctx,
                r,
                android.content.IntentFilter().apply {
                    addAction(TorService.ACTION_STATUS)
                    addAction(TorService.ACTION_ERROR)
                },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            statusReceiver = r
        }
    }

    fun stop(ctx: Context) {
        // Controller не обнуляем: IPtProxy не переживает повторный NewController
        // в одном процессе, остановленных транспортов достаточно.
        runCatching { controller?.stop(IPtProxy.Snowflake) }
        runCatching { controller?.stop(IPtProxy.Obfs4) }
        runCatching { controller?.stop(IPtProxy.MeekLite) }
        runCatching { controller?.stop(IPtProxy.Webtunnel) }
        conn?.let { runCatching { ctx.unbindService(it) } }
        conn = null
        bound = false
        torService = null
        statusReceiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        statusReceiver = null
    }
}
