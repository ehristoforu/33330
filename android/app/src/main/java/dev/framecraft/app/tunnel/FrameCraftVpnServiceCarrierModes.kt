package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.proxy.LocalHttpProxy
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startNativeCarrier(p: Profile, cfg: AppConfig) {
    thread(name = "framecraft-carrier", isDaemon = true) {
        CoreController.markConnecting(p.name.ifBlank { p.protocol }, p.protocol, "")
        CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
        Telemetry.reset()
        if (stopping) return@thread
        dev.framecraft.app.tor.HevTunnel.ensure(this)
        if (!dev.framecraft.app.tor.HevTunnel.available) {
            fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}")
            return@thread
        }
        val dns = dev.framecraft.app.network.FrameCraftNetworkHelper.dnsServers(this)
            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val res = CarrierManager.start(this, p, dns)
        if (stopping) {
            CarrierManager.stop()
            return@thread
        }
        res.onFailure { e ->
            if (!stopping) fatal("${p.protocol}: ${e.message ?: UiText.get(R.string.ui_ne_udalos_zapustit_carrier)}")
            return@thread
        }
        val socksPort = res.getOrNull() ?: return@thread
        val opened = openNativeTunResult(p, cfg, socksPort)
        if (opened.isFailure) {
            CarrierManager.stop()
            if (stopping || userStopped) return@thread
            fatal(opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004))
            return@thread
        }
        if (stopping) return@thread
        thread(name = "framecraft-carrier-watch", isDaemon = true) {
            while (!stopping && CarrierManager.isRunning() && hevOn) {
                if (!sleepQuietly(3000)) return@thread
            }
            if (!stopping) {
                val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ostanovilsya, p.protocol) }
                CarrierManager.markDead(err)
                fatal(err)
            }
        }
    }
}

internal fun FrameCraftVpnService.openNativeTunResult(p: Profile, cfg: AppConfig, socksPort: Int): Result<Unit> = synchronized(nativeLock) {
    if (tun != null || stopping) {
        return@synchronized Result.failure(
            if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
        )
    }
    val mtu = p.mtu.takeIf { it in 1281..1500 } ?: 1500
    val builder = VpnService.Builder()
        .setSession("FrameCraft ${p.protocol}")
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
    if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(DnsRouter.Cancelled())
    }
    if (stopping || userStopped) {
        cleanupNativeTun(fd)
        return@synchronized Result.failure(DnsRouter.Cancelled())
    }
    val creds = CarrierManager.currentCredentials()
    val rc = runCatching {
        dev.framecraft.app.tor.HevTunnel.nativeStart(
            dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu, creds?.username.orEmpty(), creds?.password.orEmpty()),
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
    val isDns = NativeCarrierRegistry.isDnsProtocol(p.protocol)
    if (isDns && cfg.settings.dnsHttpProxyEnabled) {
        startDnsHttpProxy(cfg.settings.dnsHttpProxyPort, socksPort, creds?.username.orEmpty(), creds?.password.orEmpty())
    }
    val tag = if (isDns) "dns" else "carrier"
    CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
    CoreController.log(UiText.get(R.string.ui_hev_socks5_tunnel_zapuschen_na_socks_127_0_0_1, tag, p.protocol, socksPort))
    updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, p.protocol))
    CoreController.log(UiText.get(R.string.ui_tun_gotov_mtu_a2c5aa, tag, p.protocol, mtu))
    startTorStats()
    AutoProbe.run(cfg.settings, socksPort, creds?.username.orEmpty(), creds?.password.orEmpty())
    Result.success(Unit)
}

internal fun FrameCraftVpnService.startDnsHttpProxy(listenPort: Int, socksPort: Int, userName: String, password: String) {
    val started = LocalHttpProxy.start(listenPort, socksPort, userName, password) { message ->
        CoreController.log("[gateway] $message")
    }
    if (started) {
        CoreController.log(UiText.get(R.string.ui_gateway_http_shlyuz_127_0_0_1_socks5_127_0_0_1, listenPort, socksPort))
    }
}

internal fun FrameCraftVpnService.stopDnsHttpProxy() {
    if (!LocalHttpProxy.isRunning()) return
    runCatching { LocalHttpProxy.stop() }
    CoreController.log(UiText.get(R.string.ui_gateway_http_shlyuz_ostanovlen))
}
