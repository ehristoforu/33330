package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import java.io.File
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startTor(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {        torProfile = p
    thread(name = "framecraft-tor", isDaemon = true) {
        CoreController.markConnecting("Tor", "tor", "tor")
        CoreController.beginPipeline(
            cfg.settings.connectionPipelineEnabled,
            provider = PipelineStepState.RUNNING,
            carrier = PipelineStepState.RUNNING,
            auth = PipelineStepState.RUNNING,
        )
        Telemetry.reset()
        if (stopping) return@thread
        val res = dev.framecraft.app.tor.TorRouter.connect(this, cfg, p) {
            if (stopping) throw dev.framecraft.app.tor.TorRouter.Cancelled()
            openTorTun(p, cfg)
        }
        res.onFailure { e ->
            if (e !is dev.framecraft.app.tor.TorRouter.Cancelled && !stopping) {
                fatal("Tor: ${e.message}")
            }
        }
    }
}

internal fun FrameCraftVpnService.openTorTun(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
    if (tun != null || stopping) return
    val builder = VpnService.Builder()
        .setSession("FrameCraft Tor")
        .setMtu(TOR_MTU)
        .addAddress("198.18.0.1", 32)
    addTunDnsServers(builder, listOf("198.18.0.2"))
    val useIpv6 = runCatching {
        builder.addAddress("fc00::1", 128)
        true
    }.getOrDefault(false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            builder.setMetered(false)
            builder.allowFamily(android.system.OsConstants.AF_INET)
            builder.allowFamily(android.system.OsConstants.AF_INET6)
        }
    }
    val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
    applyRouting(builder, routing, tunnelIpv6 = useIpv6)
    applyRoutingPackages(builder, routing)
    applyUnderlying(builder)
    val fd = runCatching { builder.establish() }.getOrElse { e ->
        fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
        return
    } ?: run {
        fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
        return
    }
    tun = fd
    onTunUp()
    hevOn = false
    if (!dev.framecraft.app.tor.HevTunnel.available) {
        fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}")
        return
    }
    if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
    if (stopping) return
    val rc = runCatching {
        dev.framecraft.app.tor.HevTunnel.nativeStart(
            dev.framecraft.app.tor.HevTunnel.config(dev.framecraft.app.tor.TorEngine.socksPort, TOR_MTU),
            fd.fd,
        )
    }.getOrElse {
        fatal(UiText.get(R.string.ui_hev_ne_zapustilsya, it.message))
        return
    }
    if (rc != 0) {
        fatal(UiText.get(R.string.ui_hev_vernul_kod, rc))
        return
    }
    hevOn = true
    CoreController.updatePipeline(
        provider = PipelineStepState.OK,
        carrier = PipelineStepState.OK,
        auth = PipelineStepState.OK,
    )
    CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = TOR_MTU)
    updateNotification(UiText.get(R.string.ui_tor_podklyuchen))
    CoreController.log(UiText.get(R.string.ui_tor_tun_gotov_socks5_127_0_0_1, dev.framecraft.app.tor.TorEngine.socksPort))
    startTorWatchdog()
    startTorStats()
    AutoProbe.run(cfg.settings, dev.framecraft.app.tor.TorEngine.socksPort)
}

internal fun FrameCraftVpnService.startTots(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
    thread(name = "framecraft-tots", isDaemon = true) {
        CoreController.markConnecting(p.name.ifBlank { "ToTS" }, "tots", "tots")
        CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
        Telemetry.reset()
        if (stopping) return@thread
        val baseDir = java.io.File(noBackupFilesDir, "tots")
        val launch = runCatching { TotsRunner.launchConfig(p, baseDir) }.getOrElse { error ->
            fatal("ToTS: ${error.message ?: UiText.get(R.string.ui_nevernaya_konfiguratsiya)}")
            return@thread
        }
        val builder = VpnService.Builder()
            .setSession("FrameCraft ToTS")
            .setMtu(launch.mtu)
            .addAddress(launch.virtualIp, 32)
        applyRouting(builder, cfg.settings.routing)
        val dns = p.dns.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        addTunDnsServers(builder, dns)
        applyRoutingPackages(builder, cfg.settings.routing)
        applyUnderlying(builder)
    val fd = runCatching { builder.establish() }.getOrElse { error ->
            fatal("TUN: establish(): ${error.message ?: error.javaClass.simpleName}")
            return@thread
        } ?: run {
            fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
            return@thread
        }
        tun = fd
        onTunUp()
        CoreController.updatePipeline(provider = PipelineStepState.OK)
        val session = TotsRunner.start(this, p, fd, onLog = { line ->
            CoreController.log("[tots] $line")
        }).getOrElse { error ->
            runCatching { fd.close() }
            if (tun === fd) tun = null
            fatal("ToTS: ${error.message ?: UiText.get(R.string.ui_yadro_ne_zapustilos)}")
            return@thread
        }
        if (stopping) {
            TotsRunner.stop()
            runCatching { fd.close() }
            if (tun === fd) tun = null
            return@thread
        }
        totsSession = session
        CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
        CoreController.setTunReady(launch.virtualIp, dns.firstOrNull().orEmpty(), launch.mtu)
        updateNotification(UiText.get(R.string.ui_tots_podklyuchen, launch.virtualIp))
        CoreController.log(UiText.get(R.string.ui_tots_podklyucheno_ip_mtu, launch.virtualIp, launch.mtu))
        AutoProbe.run(cfg.settings)
        thread(name = "framecraft-tots-watch", isDaemon = true) {
            while (!stopping && TotsRunner.isRunning() && tun === fd) {
                if (!sleepQuietly(1000)) return@thread
            }
            if (!stopping) {
                val reason = TotsRunner.currentError().ifBlank { UiText.get(R.string.ui_yadro_tots_ostanovilos) }
                TotsRunner.stop()
                fatal(reason)
            }
        }
    }
}

internal fun FrameCraftVpnService.startTorStats() {
    thread(name = "framecraft-tor-stats", isDaemon = true) {
        while (!stopping && hevOn) {
            val interactive = screenInteractive()
            if (!sleepQuietly(if (interactive) 4000L else 10_000L)) return@thread
            if (!screenInteractive()) continue
            val stats = runCatching { dev.framecraft.app.tor.HevTunnel.nativeGetStats() }.getOrNull()
                ?: continue
            if (stats.size >= 4) Telemetry.onTorBytes(stats[1], stats[3])
        }
    }
}

internal fun FrameCraftVpnService.startTorWatchdog() {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-tor-watch", isDaemon = true) {
        var lastProbe = System.currentTimeMillis()
        while (!stopping && hevOn) {
            if (!sleepQuietly(if (screenInteractive()) 15_000L else 30_000L)) return@thread
            if (stopping || !hevOn) break
            if (!dev.framecraft.app.tor.HevTunnel.available) break
            val alive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }
                .getOrElse { e ->
                    CoreController.log("[ERR] hev nativeIsRunning: ${e.message ?: e.javaClass.simpleName}")
                    false
                }
            if (!alive) {
                reconnectTor(UiText.get(R.string.ui_soedinenie_ostanovleno))
                break
            }
            if (networkDown) continue
            val now = System.currentTimeMillis()
            if (now - lastProbe > if (screenInteractive()) 45_000L else 90_000L) {
                lastProbe = now
                if (dev.framecraft.app.tor.TorEngine.probe(8000) != null) {
                    reconnectTor(UiText.get(R.string.ui_tor_ne_otvechaet))
                    break
                }
            }
        }
    }
}

internal fun FrameCraftVpnService.reconnectTor(reason: String) {
    if (stopping || reconnecting) return
    reconnecting = true
    CoreController.log(UiText.get(R.string.ui_tor_perepodklyuchenie, reason))
    hevOn = false
    runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
    runCatching { dev.framecraft.app.tor.TorRouter.stop() }
    runCatching { dev.framecraft.app.tor.TorEngine.hardStop(this) }
    runCatching { tun?.close() }
    tun = null
    thread(name = "framecraft-tor-reconnect", isDaemon = true) {
        try {
            val cfg = FrameCraftStore(this).load()
            val p = torProfileFor(cfg) ?: torProfile ?: return@thread
            torProfile = p
            CoreController.markConnecting("Tor", "tor", "tor")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            val res = dev.framecraft.app.tor.TorRouter.connect(this, cfg, p) {
                if (stopping) throw dev.framecraft.app.tor.TorRouter.Cancelled()
                openTorTun(p, cfg)
            }
            res.onFailure { e ->
                if (e !is dev.framecraft.app.tor.TorRouter.Cancelled && !stopping) fatal("Tor: ${e.message}")
            }
        } finally {
            reconnecting = false
        }
    }
}
