package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import dev.framecraft.app.R
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsRouter
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startDns(manual: Profile?, cfg: AppConfig) {
    val auto = cfg.settings.dnsAuto
    val session = synchronized(this) {
        dnsSession += 1
        dnsSession
    }
    dnsRotating = false
    thread(name = "framecraft-dns", isDaemon = true) {
        CoreController.markConnecting("DNS", "dns", if (auto) "auto" else "dns")
        CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
        Telemetry.reset()
        if (dnsStale(session)) return@thread
        val res = DnsRouter.connect(this, cfg, manual) { candidate ->
            establishDnsCandidate(candidate, cfg, session)
        }
        res.onSuccess { connected ->
            if (dnsStale(session)) return@onSuccess
            dnsActiveId = connected.id
            CoreController.updatePipeline(
                provider = PipelineStepState.OK,
                carrier = PipelineStepState.OK,
                auth = PipelineStepState.OK,
            )
            startDnsHealthWatch(session, connected, auto)
        }.onFailure { e ->
            if (e !is DnsRouter.Cancelled && !dnsStale(session)) {
                fatal("DNS: ${e.message ?: UiText.get(R.string.ui_net_podhodyaschih_klyuchey)}")
            }
        }
    }
}

internal fun FrameCraftVpnService.dnsStale(session: Int): Boolean = session != dnsSession || stopping || userStopped

internal fun FrameCraftVpnService.selectedDnsProfile(cfg: AppConfig): Profile? {
    val profiles = cfg.profiles.filter { it.compatibleWithMode("dns") }
    return profiles.firstOrNull { it.id == cfg.activeId } ?: profiles.firstOrNull()
}

internal fun FrameCraftVpnService.establishDnsCandidate(p: Profile, cfg: AppConfig, session: Int): Result<Unit> {
    if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
    CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
    CoreController.markConnecting(p.name.ifBlank { p.protocol }, "dns", p.protocol)
    runCatching { dev.framecraft.app.tor.HevTunnel.ensure(this) }
    if (!dev.framecraft.app.tor.HevTunnel.available) {
        return Result.failure(
            IllegalStateException("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}"),
        )
    }
    if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
    if (!CarrierManager.isRunning()) {
        val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ne_zapustilsya, p.protocol) }
        return Result.failure(IllegalStateException(err))
    }
    val socksPort = CarrierManager.currentSocksPort()
    if (socksPort !in 1..65535) {
        return Result.failure(IllegalStateException(UiText.get(R.string.ui_carrier_port_socks5_ne_otkryt, p.protocol)))
    }
    val opened = openNativeTunResult(p, cfg, socksPort)
    if (opened.isFailure) {
        if (!dnsStale(session)) stopNativeSession()
        if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
        return opened
    }
    return Result.success(Unit)
}

internal fun FrameCraftVpnService.probeDnsSocks(port: Int, user: String, pass: String): Boolean {
    if (port !in 1..65535) return false
    for (url in ProbePolicy.connectivityUrls.take(2)) {
        val ok = runCatching {
            val res = Socks5Wire.request(
                port, user, pass, url,
                maxBody = 32,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 6_000,
                totalTimeoutMs = 8_000L,
            )
            ProbePolicy.isReachableResponse(res.code)
        }.getOrDefault(false)
        if (ok) return true
    }
    return false
}

internal fun FrameCraftVpnService.startDnsHealthWatch(session: Int, profile: Profile, auto: Boolean) {
    thread(name = "framecraft-dns-watch", isDaemon = true) {
        var fails = 0
        var nextProbe = System.currentTimeMillis() + 8_000L
        while (!dnsStale(session) && hevOn) {
            val interactive = screenInteractive()
            if (!sleepQuietly(if (interactive) 3_000L else 10_000L)) return@thread
            if (dnsStale(session) || !hevOn) return@thread
            if (!CarrierManager.isRunning()) {
                val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ostanovilsya, profile.protocol) }
                if (auto) {
                    CoreController.log(UiText.get(R.string.ui_dns_router_507d13, err))
                    rotateDns(err)
                } else {
                    CarrierManager.markDead(err)
                    fatal(err)
                }
                return@thread
            }
            val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
            if (!hevAlive) {
                val err = UiText.get(R.string.ui_soedinenie_ostanovleno)
                if (auto) rotateDns(err) else fatal(err)
                return@thread
            }
            if (networkDown) continue
            val now = System.currentTimeMillis()
            if (now < nextProbe) continue
            nextProbe = now + if (!interactive) 30_000L else if (auto) 20_000L else 15_000L
            val creds = CarrierManager.currentCredentials()
            if (probeDnsSocks(CarrierManager.currentSocksPort(), creds?.username.orEmpty(), creds?.password.orEmpty())) {
                fails = 0
                continue
            }
            fails++
            val label = profile.name.ifBlank { profile.protocol }
            CoreController.log(UiText.get(R.string.ui_dns_proverka_ne_proshla_2, fails, label))
            if (fails >= 2) {
                if (auto) rotateDns(UiText.get(R.string.ui_klyuch_ne_otvechaet)) else fatal(UiText.get(R.string.ui_dns_ne_otvechaet))
                return@thread
            }
        }
    }
}

internal fun FrameCraftVpnService.rotateDns(reason: String) {
    if (stopping || userStopped || dnsRotating) return
    val cfg = FrameCraftStore(this).load()
    if (!cfg.settings.dnsAuto) {
        fatal(UiText.get(R.string.ui_dns_ne_otvechaet))
        return
    }
    val failedId = dnsActiveId
    dnsRotating = true
    CoreController.log(UiText.get(R.string.ui_dns_router_pereklyuchenie, reason))
    thread(name = "framecraft-dns-rotate", isDaemon = true) {
        try {
            if (stopping || userStopped) return@thread
            stopNativeSession()
            dnsActiveId = ""
            if (stopping || userStopped) return@thread
            val session = synchronized(this) {
                dnsSession += 1
                dnsSession
            }
            val manual = selectedDnsProfile(cfg)
            CoreController.markConnecting("DNS", "dns", "auto")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            val res = DnsRouter.connect(this, cfg, manual, rotateFrom = failedId) { candidate ->
                establishDnsCandidate(candidate, cfg, session)
            }
            res.onSuccess { connected ->
                if (dnsStale(session)) return@onSuccess
                dnsActiveId = connected.id
                CoreController.updatePipeline(
                    provider = PipelineStepState.OK,
                    carrier = PipelineStepState.OK,
                    auth = PipelineStepState.OK,
                )
                startDnsHealthWatch(session, connected, auto = true)
            }.onFailure { e ->
                if (e !is DnsRouter.Cancelled && !dnsStale(session)) {
                    fatal("DNS: ${e.message ?: UiText.get(R.string.ui_net_podhodyaschih_klyuchey)}")
                }
            }
        } finally {
            dnsRotating = false
        }
    }
}
