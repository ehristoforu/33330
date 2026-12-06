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
                "IPtProxy не инициализировался (${ptVersions()})${TorBoot.logTail()}",
            )
            runCatching { c.stop(plugin) }
            if (plugin == IPtProxy.Snowflake) TorSpecWriter.configureSnowflake(c, spec)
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
            if (ptPort == 0) throw IllegalStateException("Транспорт ${spec.pluginKey} не открыл порт${TorBoot.logTail()}")
            CoreController.log("[tor] транспорт ${spec.pluginKey} на 127.0.0.1:$ptPort")
        }

        TorSpecWriter.writeTorrc(ctx, spec, p, ptPort)
        bindTor(ctx)
        val svc = torService ?: throw IllegalStateException("TorService недоступен")
        TorBoot.waitSocks(svc, ::checkCancel) { addr, port ->
            socksAddr = addr
            socksPort = port
        }
        TorBoot.waitBootstrap(svc, stallTimeoutSec, ::checkCancel) { pct ->
            CoreController.setTorProgress(pct)
            TorRouter.onProgress(pct)
        }
        TorBoot.waitReady(socksPort, ::checkCancel)
        TorBoot.refreshDns(svc) { addr, port ->
            dnsAddr = addr
            dnsPort = port
        }
        CoreController.log("[tor] SOCKS $socksAddr готов")
    }

    /** null = Tor проксирует, иначе текст ошибки. Используется watchdog-ом. */
    fun probe(): String? = TorBoot.probe(socksPort)

    internal fun sharedController(ctx: Context): Controller? = controllerOnce(ctx)

    /** Реальный SocksPort и статусы Tor приходят из control-соединения TorService. */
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
