package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
import java.util.concurrent.atomic.AtomicLong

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
    private val runGen = AtomicLong(0)
    @Volatile private var pluginActive = false

    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    class TorCancelled : Exception(UiText.get(R.string.ui_podklyuchenie_otmeneno))
    class TorStalled(message: String) : Exception(message)

    fun start(
        ctx: Context,
        p: Profile,
        cfg: AppConfig,
        stallTimeoutSec: Int = 0,
        spec: TorSpec? = null,
    ): Result<Unit> = runCatching {
        if (bound || torService != null || conn != null) hardStop(ctx)
        cancelled = false
        val gen = runGen.incrementAndGet()
        resetAddrs()
        val s = spec ?: TorPlanner.build(ctx, cfg, p)
        CoreController.log(UiText.get(R.string.ui_tor_popytka_mostov, s.label, s.bridges.size))
        startAttempt(ctx, s, p, cfg, stallTimeoutSec, gen)
    }

    private fun resetAddrs() {
        socksPort = SOCKS_PORT
        dnsPort = DNS_PORT
        socksAddr = "127.0.0.1:$SOCKS_PORT"
        dnsAddr = "127.0.0.1:$DNS_PORT"
    }

    private fun checkCancel(gen: Long) {
        if (cancelled || runGen.get() != gen) throw TorCancelled()
    }

    fun hardStop(ctx: Context) {
        cancelled = true
        runGen.incrementAndGet()
        val c = controller
        if (pluginActive) {
            pluginActive = false
            runCatching { c?.stop(IPtProxy.Snowflake) }
            runCatching { c?.stop(IPtProxy.Obfs4) }
            runCatching { c?.stop(IPtProxy.MeekLite) }
            runCatching { c?.stop(IPtProxy.Webtunnel) }
        }
        val oldConn = conn
        conn = null
        bound = false
        val oldService = torService
        torService = null
        if (oldConn != null) runCatching { ctx.unbindService(oldConn) }
        if (oldService != null) runCatching { ctx.stopService(Intent(ctx, TorService::class.java)) }
        resetAddrs()
    }

    private fun startAttempt(ctx: Context, spec: TorSpec, p: Profile, cfg: AppConfig, stallTimeoutSec: Int, gen: Long) {
        var ptPort = 0
        val plugin = spec.plugin
        if (plugin != null) {
            val c = controllerOnce(ctx) ?: throw IllegalStateException(
                UiText.get(R.string.ui_iptproxy_ne_zapustilsya_19843c, ptVersions(), TorBoot.logTail()),
            )
            runCatching { c.stop(plugin) }
            if (plugin == IPtProxy.Snowflake) TorSpecWriter.configureSnowflake(c, spec)
            pluginActive = true
            c.start(plugin, null)
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline) {
                checkCancel(gen)
                val port = c.port(plugin)
                if (port in 1..65535) {
                    ptPort = port.toInt()
                    break
                }
                Thread.sleep(50)
            }
            if (ptPort == 0) throw IllegalStateException(UiText.get(R.string.ui_transport_ne_otkryl_port, spec.label, spec.pluginKey, TorBoot.logTail()))
            CoreController.log(UiText.get(R.string.ui_tor_transport_na_127_0_0_1, spec.label, spec.pluginKey, ptPort))
        }

        TorSpecWriter.writeTorrc(ctx, spec, p, ptPort, cfg.settings)
        bindTor(ctx, gen)
        checkCancel(gen)
        val svc = torService ?: throw IllegalStateException(UiText.get(R.string.ui_torservice_ne_zapuschen))
        TorBoot.waitSocks(svc, { checkCancel(gen) }) { addr, port ->
            socksAddr = addr
            socksPort = port
        }
        checkCancel(gen)
        TorBoot.waitBootstrap(svc, stallTimeoutSec, { checkCancel(gen) }) { pct ->
            CoreController.setTorProgress(pct)
            TorRouter.onProgress(pct)
        }
        checkCancel(gen)
        TorBoot.waitReady(socksPort, { checkCancel(gen) }, svc)
        checkCancel(gen)
        TorBoot.refreshDns(svc) { addr, port ->
            dnsAddr = addr
            dnsPort = port
        }
        checkCancel(gen)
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
            }

            override fun error(name: String?, error: Exception?) {
            }

            override fun stopped(name: String?, error: Exception?) {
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
    }.getOrElse { UiText.get(R.string.ui_iptproxy_ne_zagruzilsya, it.message) }

    private fun bindTor(ctx: Context, gen: Long) {
        if (bound && torService != null) return
        val oldConn = conn
        conn = null
        bound = false
        torService = null
        if (oldConn != null) runCatching { ctx.unbindService(oldConn) }
        val latch = CountDownLatch(1)
        val sc = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (cancelled || runGen.get() != gen) {
                    latch.countDown()
                    return
                }
                val svc = (binder as? TorService.LocalBinder)?.getService()
                if (svc == null) {
                    CoreController.log(UiText.get(R.string.ui_tor_binder_ne_localbinder, binder?.javaClass?.name))
                    latch.countDown()
                    return
                }
                torService = svc
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (runGen.get() == gen) {
                    bound = false
                    torService = null
                }
            }
        }
        val started = ctx.bindService(Intent(ctx, TorService::class.java), sc, Context.BIND_AUTO_CREATE)
        if (!started) throw IllegalStateException(UiText.get(R.string.ui_bindservice_torservice_vernul_false))
        conn = sc
        if (cancelled || runGen.get() != gen) {
            if (conn === sc) conn = null
            runCatching { ctx.unbindService(sc) }
            throw TorCancelled()
        }
        val bindEnd = System.currentTimeMillis() + 60_000
        var connected = false
        while (System.currentTimeMillis() < bindEnd) {
            checkCancel(gen)
            if (latch.await(100, TimeUnit.MILLISECONDS)) {
                connected = true
                break
            }
        }
        checkCancel(gen)
        if (!connected) throw IllegalStateException(UiText.get(R.string.ui_torservice_ne_podklyuchilsya_za_60_s))
        val svc = torService ?: throw IllegalStateException(UiText.get(R.string.ui_torservice_vernul_ne_lokalnyy_binder))
        val ctrlEnd = System.currentTimeMillis() + 60_000
        while (svc.torControlConnection == null && System.currentTimeMillis() < ctrlEnd) {
            checkCancel(gen)
            Thread.sleep(50)
        }
        checkCancel(gen)
        if (svc.torControlConnection == null) {
            throw IllegalStateException(UiText.get(R.string.ui_torservice_ne_otkryl_controlsocket_za_60_s))
        }
        bound = true
    }

    fun stop(ctx: Context) {
        hardStop(ctx)
    }
}
