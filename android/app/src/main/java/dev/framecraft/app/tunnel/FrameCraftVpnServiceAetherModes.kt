package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.AetherEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.dns.DnsRouter
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startAetherMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-aether", isDaemon = true) {
        try {
            CoreController.markConnecting("Aether", BaseModeCatalog.AETHER, "aether")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            if (!AetherEngine.available(this)) error(UiText.get(R.string.ui_aether_modul_ne_ustanovlen))
            val port = AetherEngine.reservePort()
            val launch = AetherEngine.start(this, s, port) { line ->
                val clean = line.trim().take(300)
                if (clean.isNotEmpty()) CoreController.log("[aether] $clean")
            }.getOrElse { error("Aether: ${it.message ?: UiText.get(R.string.ui_ne_zapustilsya)}") }
            aetherLaunch = launch
            var ready = false
            val deadline = System.currentTimeMillis() + 90_000L
            while (!stopping && !baseStale(session) && launch.process.isAlive && System.currentTimeMillis() < deadline) {
                if (AetherEngine.socksReady(port)) {
                    ready = true
                    break
                }
                sleepQuietly(300L)
            }
            if (baseStale(session) || stopping) {
                AetherEngine.stop(launch)
                return@thread
            }
            if (!ready) {
                AetherEngine.stop(launch)
                error(UiText.get(R.string.ui_aether_socks_ne_podnyalsya))
            }
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            val opened = openAetherTun(cfg, port)
            if (opened.isFailure) {
                AetherEngine.stop(launch)
                aetherLaunch = null
                if (!baseStale(session)) error("Aether: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                return@thread
            }
            modeOn = true
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            updateNotification(UiText.get(R.string.ui_aether_podklyuchen))
            CoreController.log(UiText.get(R.string.ui_mode_aether_podklyuchen_socks_127_0_0_1, port))
            AutoProbe.run(s, port)
            startAetherWatchdog(session)
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            AetherEngine.stop(aetherLaunch)
            aetherLaunch = null
            if (!baseStale(session) && !stopping && !userStopped) fatal(message)
        }
    }
}

internal fun FrameCraftVpnService.openAetherTun(cfg: AppConfig, socksPort: Int): Result<Unit> = synchronized(nativeLock) {
    if (tun != null || stopping) {
        return@synchronized Result.failure(
            if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
        )
    }
    val mtu = BASE_MTU
    val routing = cfg.settings.routing
    val builder = VpnService.Builder()
        .setSession("FrameCraft Aether")
        .setMtu(mtu)
        .addAddress("198.18.0.1", 32)
    addTunDnsServers(builder, listOf("198.18.0.2"))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            builder.setMetered(false)
            builder.allowFamily(android.system.OsConstants.AF_INET)
        }
    }
    applyRouting(builder, routing)
    runCatching { builder.addDisallowedApplication(packageName) }
    runCatching { builder.addDisallowedApplication("com.android.vending") }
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
    dev.framecraft.app.tor.HevTunnel.ensure(this)
    val rc = runCatching {
        dev.framecraft.app.tor.HevTunnel.nativeStart(
            dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu),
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
    CoreController.log(UiText.get(R.string.ui_aether_tun_gotov_mtu, mtu))
    startTorStats()
    Result.success(Unit)
}

internal fun FrameCraftVpnService.startAetherWatchdog(session: Int) {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-aether-watch", isDaemon = true) {
        while (!stopping && modeOn && !baseStale(session) && hevOn) {
            if (!sleepQuietly(3000)) break
            val launch = aetherLaunch ?: break
            if (!launch.process.isAlive) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_aether_protsess_ostanovilsya))
                break
            }
            val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
            if (!hevAlive) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_aether_soedinenie_ostanovilos))
                break
            }
        }
    }
}
