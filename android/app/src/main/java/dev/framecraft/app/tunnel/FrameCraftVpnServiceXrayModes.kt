package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayProbeSelector
import dev.framecraft.app.xray.XrayRuntime
import dev.framecraft.app.xray.XraySession
import dev.framecraft.app.xray.XrayStore
import dev.framecraft.app.dns.DnsRouter
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startXray(cfg: AppConfig) {
    thread(name = "framecraft-xray", isDaemon = true) {
        CoreController.markConnecting("Ray", "xray", XrayCatalog.label(cfg.settings.xrayMode))
        CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
        Telemetry.reset()
        if (stopping) return@thread
        val force = xrayForceRefresh
        xrayForceRefresh = false
        val session = XrayRuntime.start(
            context = this,
            settings = cfg.settings,
            wifiNetwork = BaseSmartPicker.isWifi(this),
            forceRefresh = force,
            masqueCallback = this,
            onLog = { line -> CoreController.log("[ray] $line") },
            onBalancer = { alive, total -> onXrayBalancer(alive, total) },
        ).getOrElse { error ->
            if (!stopping && !userStopped) fatal("Ray: ${error.message ?: UiText.get(R.string.ui_ne_udalos_zapustit)}")
            return@thread
        }
        if (stopping || userStopped) {
            runCatching { session.launch.close() }
            return@thread
        }
        xraySession = session
        xrayProbeFailures = 0
        CoreController.updatePipeline(provider = PipelineStepState.OK)
        val opened = openXrayTun(cfg, session)
        if (opened.isFailure) {
            runCatching { session.launch.close() }
            xraySession = null
            if (stopping || userStopped) return@thread
            fatal("Ray: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
            return@thread
        }
        CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
        CoreController.log(UiText.get(R.string.ui_ray_podklyucheno, session.label))
        updateNotification(UiText.get(R.string.ui_ray_podklyuchen, session.label))
        AutoProbe.run(cfg.settings, session.launch.socksPort, session.launch.username, session.launch.password)
        startXrayWatchdog()
    }
}

internal fun FrameCraftVpnService.onXrayBalancer(alive: Int, total: Int) {
    if (xrayAlive == alive) return
    xrayAlive = alive
    CoreController.log(UiText.get(R.string.ui_ray_rabochie_klyuchi_iz, alive, total))
}

internal fun FrameCraftVpnService.openXrayTun(cfg: AppConfig, session: XraySession): Result<Unit> = synchronized(nativeLock) {
    if (tun != null || stopping) {
        return@synchronized Result.failure(
            if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
        )
    }
    val mtu = BASE_MTU
    val builder = VpnService.Builder()
        .setSession("FrameCraft Ray")
        .setMtu(mtu)
        .addAddress("198.18.0.1", 32)
    addTunDnsServers(builder, listOf("198.18.0.2"))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            builder.setMetered(false)
            builder.allowFamily(android.system.OsConstants.AF_INET)
        }
    }
    val routing = cfg.settings.routing
    applyRouting(builder, routing)
    applyRoutingPackages(builder, routing)
    applyUnderlying(builder)
    val fd = runCatching { builder.establish() }.getOrElse { e ->
        return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
    } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
    tun = fd
    onTunUp()
    hevOn = false
    if (!sleepQuietly(DELAY_FD_LISTEN_MS)) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(DnsRouter.Cancelled())
    }
    if (stopping || userStopped) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(DnsRouter.Cancelled())
    }
    val launch = session.launch
    val rc = runCatching {
        dev.framecraft.app.tor.HevTunnel.nativeStart(
            dev.framecraft.app.tor.HevTunnel.config(launch.socksPort, mtu, launch.username, launch.password),
            fd.fd,
        )
    }.getOrElse { e ->
        cleanupNativeTun(fd)
        return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_ne_zapustilsya, e.message ?: e.javaClass.simpleName)))
    }
    if (rc != 0) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_vernul_kod, rc)))
    }
    hevOn = true
    CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
    CoreController.log(UiText.get(R.string.ui_ray_tun_gotov_mtu, mtu))
    startTorStats()
    Result.success(Unit)
}

internal fun FrameCraftVpnService.startXrayWatchdog() {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-xray-watch", isDaemon = true) {
        var lastCheck = 0L
        while (!stopping && hevOn) {
            if (!sleepQuietly(if (screenInteractive()) 5_000L else 10_000L)) return@thread
            val current = xraySession ?: break
            if (!current.launch.isAlive()) {
                if (!stopping && !userStopped) {
                    fatal("Ray: ${current.launch.lastError.ifBlank { UiText.get(R.string.ui_yadro_ostanovilos) }}")
                }
                break
            }
            if (networkDown) continue
            val now = System.currentTimeMillis()
            if (now - lastCheck < if (screenInteractive()) 20_000L else 45_000L) continue
            lastCheck = now
            val launch = current.launch
            val healthy = XrayProbeSelector.healthyAt(
                launch.socksPort, launch.username, launch.password, current.probeIndex, 5_000,
            )
            if (healthy) {
                xrayProbeFailures = 0
                continue
            }
            val working = XrayProbeSelector.firstWorkingIndex(
                launch.socksPort, launch.username, launch.password, current.probeIndex, 5_000,
            )
            if (working != null) {
                XrayStore(this).saveProbeIndex(working)
                CoreController.log(UiText.get(R.string.ui_ray_proverka_soedineniya_pereklyuchenie))
                val switched = XrayRuntime.switchProbe(
                    this, current, working,
                    onLog = { line -> CoreController.log("[ray] $line") },
                    onBalancer = { alive, total -> onXrayBalancer(alive, total) },
                )
                if (switched.isFailure) {
                    fatal("Ray: ${switched.exceptionOrNull()?.message ?: UiText.get(R.string.ui_proverka_soedineniya_ne_vypolnena)}")
                    break
                }
                xraySession = switched.getOrNull()
                xrayProbeFailures = 0
                CoreController.log(UiText.get(R.string.ui_ray_proverka_soedineniya_obnovlena))
                continue
            }
            xrayProbeFailures++
            CoreController.log(UiText.get(R.string.ui_ray_net_otveta_cherez_uzel_popytka, xrayProbeFailures))
            if (xrayProbeFailures >= 2) {
                xrayForceRefresh = true
                scheduleReconnect(UiText.get(R.string.ui_ray_soedineniya_ne_otvechayut), fast = true)
                break
            }
        }
    }
}
