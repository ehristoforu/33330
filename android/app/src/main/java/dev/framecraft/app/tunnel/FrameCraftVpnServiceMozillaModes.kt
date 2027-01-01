package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.dns.DnsRouter
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startMozillaMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-mozilla", isDaemon = true) {
        try {
            CoreController.markConnecting("Guardian", BaseModeCatalog.MOZILLA, "mozilla")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            MozillaService.ensureStarted(this).getOrElse {
                error("Guardian: ${it.message ?: UiText.get(R.string.ui_dvizhok_ne_zapustilsya)}")
            }
            if (baseStale(session) || stopping) return@thread
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            val state = MozillaService.connectVpn(this, s).getOrElse {
                error("Guardian: ${it.message ?: UiText.get(R.string.ui_podklyuchenie_ne_udalos)}")
            }
            if (baseStale(session) || stopping) {
                MozillaService.disconnectVpn()
                return@thread
            }
            val socksPort = MozillaService.socksPort()
            if (socksPort <= 0) error(UiText.get(R.string.ui_guardian_socks_ne_zapuschen))
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            val opened = openMozillaTun(cfg, socksPort)
            if (opened.isFailure) {
                MozillaService.disconnectVpn()
                if (!baseStale(session)) error("Guardian: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                return@thread
            }
            modeOn = true
            updateNotification(UiText.get(R.string.ui_guardian_podklyuchen))
            val transport = state.engine.transport.ifBlank { state.config.transport }
            CoreController.log(UiText.get(R.string.ui_mode_guardian_podklyuchen_socks_127_0_0_1, socksPort, transport))
            AutoProbe.run(s, socksPort)
            startMozillaWatchdog(session)
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            MozillaService.disconnectVpn()
            if (!baseStale(session) && !stopping && !userStopped) {
                fatal(if (message.startsWith("Guardian")) message else "Guardian: $message")
            }
        }
    }
}

internal fun FrameCraftVpnService.openMozillaTun(
    cfg: AppConfig,
    socksPort: Int,
    sessionName: String = "FrameCraft Guardian",
    tag: String = "guardian",
    startStats: Boolean = true,
): Result<Unit> {
    val fd = establishMozillaTun(cfg, sessionName).getOrElse { return Result.failure(it) }
    return startMozillaEngine(fd, socksPort, tag, BASE_MTU, startStats)
}

internal fun FrameCraftVpnService.establishMozillaTun(
    cfg: AppConfig,
    sessionName: String,
    extraDns: List<String> = emptyList(),
): Result<ParcelFileDescriptor> = synchronized(nativeLock) {
    if (tun != null || stopping) {
        return@synchronized Result.failure(
            if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
        )
    }
    val mtu = BASE_MTU
    val routing = cfg.settings.routing
    val builder = VpnService.Builder()
        .setSession(sessionName)
        .setMtu(mtu)
        .addAddress("172.19.0.1", 30)
    addTunDnsServers(builder, listOf("172.19.0.2") + extraDns)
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
    val underlying = defaultNetwork ?: physicalNetwork()
    if (underlying != null) {
        defaultNetwork = underlying
        runCatching { builder.setUnderlyingNetworks(arrayOf(underlying)) }
    } else {
        applyUnderlying(builder)
    }
    val fd = runCatching { builder.establish() }.getOrElse { e ->
        return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
    } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
    tun = fd
    onTunUp()
    hevOn = false
    Result.success(fd)
}

internal fun FrameCraftVpnService.startMozillaEngine(
    fd: ParcelFileDescriptor,
    socksPort: Int,
    tag: String,
    mtu: Int,
    startStats: Boolean,
): Result<Unit> = synchronized(nativeLock) {
    if (stopping || userStopped) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(DnsRouter.Cancelled())
    }
    if (tun !== fd) {
        return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_zakryt)))
    }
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
            dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu, mozilla = true, pipeline = tag != "psiphon", udpOverTcp = tag == "psiphon"),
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
    CoreController.setTunReady("172.19.0.1", dns = "172.19.0.2", mtu = mtu)
    CoreController.log(UiText.get(R.string.ui_tun_gotov_mtu, tag, mtu))
    if (startStats) startTorStats()
    Result.success(Unit)
}

internal fun FrameCraftVpnService.notifyMozillaNetwork(connected: Boolean) {
    thread(name = "framecraft-mozilla-net", isDaemon = true) {
        runCatching { MozillaService.notifyNetwork(this, connected) }
    }
}

internal fun FrameCraftVpnService.startMozillaWatchdog(session: Int) {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-mozilla-watch", isDaemon = true) {
        while (!stopping && modeOn && !baseStale(session) && hevOn) {
            if (!sleepQuietly(3000)) break
            if (!MozillaService.processAlive()) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_guardian_protsess_ostanovilsya))
                break
            }
            val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
            if (!hevAlive) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_guardian_soedinenie_ostanovilos))
                break
            }
        }
    }
}
