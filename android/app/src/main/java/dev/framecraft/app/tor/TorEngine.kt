package dev.framecraft.app.tor

import IPtProxy.Controller
import IPtProxy.IPtProxy
import IPtProxy.OnTransportEvents
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreController
import org.torproject.jni.TorService
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object TorEngine {
    const val SOCKS_PORT = 9050
    const val DNS_PORT = 5353

    @Volatile var socksPort: Int = SOCKS_PORT
        private set
    @Volatile var dnsPort: Int = DNS_PORT
        private set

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
        if (bound || torService != null) hardStop(ctx)
        cancelled = false
        resetAddrs()
        val s = spec ?: TorPlanner.build(ctx, cfg, p)
        CoreController.log("[tor] попытка: ${s.label} · мостов ${s.bridges.size}")
        startAttempt(ctx, s, p, cfg, stallTimeoutSec)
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

    fun hardStop(ctx: Context) {
        cancelled = true
        runCatching { controller?.stop(IPtProxy.Snowflake) }
        runCatching { controller?.stop(IPtProxy.Obfs4) }
        runCatching { controller?.stop(IPtProxy.MeekLite) }
        runCatching { controller?.stop(IPtProxy.Webtunnel) }
        conn?.let { runCatching { ctx.unbindService(it) } }
        conn = null
        bound = false
        val old = torService
        runCatching { ctx.stopService(Intent(ctx, TorService::class.java)) }
        torService = null
        if (old != null) {
            val end = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < end) {
                val phase = runCatching { old.getInfo("status/bootstrap-phase") }.getOrNull()
                if (phase.isNullOrBlank()) break
                Thread.sleep(50)
            }
            Thread.sleep(100)
        }
        resetAddrs()
    }

    private fun startAttempt(ctx: Context, spec: TorSpec, p: Profile, cfg: AppConfig, stallTimeoutSec: Int) {
        var ptPort = 0
        val plugin = spec.plugin
        if (plugin != null) {
            val c = controllerOnce(ctx) ?: throw IllegalStateException(
                "IPtProxy не инициализировался (${ptVersions()})${TorBoot.logTail()}",
            )
            runCatching { c.stop(plugin) }
            if (plugin == IPtProxy.Snowflake) TorSpecWriter.configureSnowflake(c, spec)
            c.start(plugin, null)
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline) {
                checkCancel()
                val port = c.port(plugin)
                if (port in 1..65535) {
                    ptPort = port.toInt()
                    break
                }
                Thread.sleep(50)
            }
            if (ptPort == 0) throw IllegalStateException("${spec.label}: транспорт ${spec.pluginKey} не открыл порт${TorBoot.logTail()}")
            CoreController.log("[tor] ${spec.label} · транспорт ${spec.pluginKey} на 127.0.0.1:$ptPort")
        }

        TorSpecWriter.writeTorrc(ctx, spec, p, ptPort, cfg.settings)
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

    fun probe(timeoutMs: Int = 20_000): String? = TorBoot.probe(socksPort, timeoutMs)

    internal fun sharedController(ctx: Context): Controller? = controllerOnce(ctx)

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
            override fun connected(name: String?) {
                dev.framecraft.app.tunnel.CoreController.log("[tor] PT $name подключён")
            }

            override fun error(name: String?, error: Exception?) {
                dev.framecraft.app.tunnel.CoreController.log("[tor] PT $name ошибка: ${error?.message ?: "неизвестно"}")
            }

            override fun stopped(name: String?, error: Exception?) {
                if (error != null) {
                    dev.framecraft.app.tunnel.CoreController.log("[tor] PT $name остановлен: ${error.message}")
                }
            }
        }
        for (base in listOf(ctx.filesDir, ctx.noBackupFilesDir, ctx.cacheDir)) {
            val dir = File(base, "iptproxy").apply { mkdirs() }
            for (logging in listOf(false, true)) {
                val c = runCatching {
                    IPtProxy.newController(dir.absolutePath, true, logging, "INFO", events)
                }.getOrNull()
                if (c != null) {
                    dev.framecraft.app.tunnel.CoreController.log("[tor] PT init: ${dir.absolutePath}, logging=$logging")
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
        if (bound && torService != null) return
        conn?.let { runCatching { ctx.unbindService(it) } }
        conn = null
        bound = false
        torService = null
        registerTorStatus(ctx)
        val latch = CountDownLatch(1)
        val sc = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val svc = (binder as? TorService.LocalBinder)?.getService()
                if (svc == null) {
                    dev.framecraft.app.tunnel.CoreController.log(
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
                            Thread.sleep(50)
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
        val started = ctx.bindService(Intent(ctx, TorService::class.java), sc, Context.BIND_AUTO_CREATE)
        conn = sc
        if (!started) throw IllegalStateException("bindService TorService вернул false")
        if (!latch.await(60, TimeUnit.SECONDS)) {
            throw IllegalStateException("TorService не подключился за 60 с")
        }
        val svc = torService ?: throw IllegalStateException("TorService вернул не локальный binder")
        if (svc.torControlConnection == null) {
            throw IllegalStateException("TorService не открыл ControlSocket за 60 с")
        }
        bound = true
        dev.framecraft.app.tunnel.CoreController.log("[tor] TorService подключён")
    }

    private fun registerTorStatus(ctx: Context) {
        if (statusReceiver != null) return
        runCatching { TorService.setBroadcastPackageName(ctx.packageName) }
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == TorService.ACTION_ERROR) {
                    val msg = intent.getStringExtra("android.intent.extra.TEXT") ?: return
                    dev.framecraft.app.tunnel.CoreController.log("[ERR] Tor: $msg")
                    return
                }
                val status = intent?.getStringExtra(TorService.EXTRA_STATUS) ?: return
                dev.framecraft.app.tunnel.CoreController.log("[tor] статус: $status")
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
