package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.PsiphonWarpBridge
import dev.framecraft.app.connect.LanternApi
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.LanternTunHandoff
import dev.framecraft.app.connect.LanternTunRequest
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.network.SystemDnsPolicy
import java.net.InetAddress
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startLanternMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    lanternHealthRecovery = false
    lanternVerified = false
    thread(name = "framecraft-lantern", isDaemon = true) {
        val attempt = LanternEngine.armForStart()
        var active = false
        try {
            CoreController.markConnecting("Lantern", BaseModeCatalog.LANTERN, "lantern")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session) || stopping || userStopped) return@thread
            if (!LanternEngine.available(this)) error(UiText.get(R.string.ui_lantern_modul_ne_ustanovlen))
            val s = FrameCraftStore(this).load().settings
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            if (s.lanternViaWarp) {
                val warpPort = PsiphonWarpBridge.start(this, s, this).getOrElse {
                    error("Lantern WARP: ${it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_kanal_ne_podnyalsya)}")
                }
                psiphonWarp = true
                LanternEngine.warpSocksPort = warpPort
                CoreController.log(UiText.get(R.string.ui_lantern_kanal_warp_masque_socks_127_0_0_1, warpPort))
            } else {
                LanternEngine.warpSocksPort = 0
            }
            CoreController.log(UiText.get(R.string.ui_lantern_zapusk_dvizhka))
            if (!LanternEngine.ensureSidecarForConnect(this, attempt)) {
                if (!LanternEngine.isCurrent(attempt)) return@thread
                error("Lantern: ${LanternEngine.errorMessage()}")
            }
            if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
            LanternEngine.onHealthVerdict = { reason ->
                if (!stopping && !userStopped && modeOn && lanternVerified && !lanternHealthRecovery) {
                    lanternHealthRecovery = true
                    thread(name = "framecraft-lantern-health", isDaemon = true) {
                        CoreController.log(UiText.get(R.string.ui_lantern_degradatsiya, reason))
                        if (!stopping && !userStopped && modeOn) {
                            lanternDeaths += 1
                            if (lanternDeaths >= 3) {
                                CoreController.log(UiText.get(R.string.ui_lantern_degradatsiya_3_raza_podryad_avtovosstano))
                                lanternDeaths = 0
                                failPermanently(UiText.get(R.string.ui_lantern_soedinenie_degradirovalo))
                            } else {
                                fatal(UiText.get(R.string.ui_lantern_soedinenie_degradirovalo))
                            }
                        }
                    }
                }
            }
            if (!LanternEngine.startTunHandoffService(this, { request -> establishLanternTun(request) })) {
                if (!LanternEngine.isCurrent(attempt)) return@thread
                error("Lantern: ${LanternTunHandoff.errorText().ifBlank { UiText.get(R.string.ui_tun_handoff_ne_zapuschen) }}")
            }
            if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
            CoreController.log(UiText.get(R.string.ui_lantern_podklyuchenie_k_publichnym_serveram))
            if (!LanternEngine.connect(this, attempt)) {
                if (!LanternEngine.isCurrent(attempt)) return@thread
                error("Lantern: ${LanternEngine.errorMessage()}")
            }
            if (!LanternEngine.isCurrent(attempt) || baseStale(session) || stopping || userStopped) return@thread
            val pinned = s.lanternServerTag.trim()
            if (pinned.isNotEmpty()) {
                val selection = runCatching { LanternApi.selectServer(pinned) }.getOrNull()
                if (!selection.isNullOrBlank()) {
                    CoreController.log(UiText.get(R.string.ui_lantern_vybor_servera, selection))
                } else {
                    CoreController.log(UiText.get(R.string.ui_lantern_vybor_servera_ne_primenen, pinned))
                }
            }
            if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
            lanternDeaths = 0
            active = true
            modeOn = true
            updateNotification(UiText.get(R.string.ui_lantern_podklyuchen))
            CoreController.log(UiText.get(R.string.ui_mode_lantern_podklyuchen_tun_dvizhka))
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            startLanternStats(session)
            startLanternVerification(session)
            startLanternWatchdog(session)
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lanternVerified = false
            if (LanternEngine.cancelConnect(attempt)) {
                synchronized(nativeLock) {
                    if (LanternEngine.isStoppingAttempt(attempt)) {
                        runCatching { tun?.close() }
                        tun = null
                    }
                    modeOn = false
                }
                runCatching { LanternEngine.shutdown() }
            }
            stopPsiphonWarp()
            if (!baseStale(session) && !stopping && !userStopped) {
                fatal(if (message.startsWith("Lantern")) message else "Lantern: $message")
            }
        } finally {
            LanternEngine.attemptFinished(attempt)
            if (!active) {
                stopPsiphonWarp()
                LanternEngine.warpSocksPort = 0
            }
        }
    }
}

internal fun FrameCraftVpnService.establishLanternTun(request: LanternTunRequest): ParcelFileDescriptor = synchronized(nativeLock) {
    if (stopping || userStopped) error(UiText.get(R.string.ui_soedinenie_ostanavlivaetsya))
    val routing = FrameCraftStore(this).load().settings.routing
    val builder = VpnService.Builder()
        .setSession("FrameCraft Lantern")
        .setMtu(request.mtu)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching { builder.setMetered(false) }
    }
    for ((address, prefix) in request.inet4) builder.addAddress(address, prefix)
    for ((address, prefix) in request.inet6) runCatching { builder.addAddress(address, prefix) }
    if (request.autoRoute) {
        val dns = request.dnsServers.ifEmpty { listOf("172.19.0.2") }
        addTunDnsServers(builder, dns)
        val systemDns = BypassRoutes.parseCidrs(SystemDnsPolicy.bypassAddresses(this))
        val systemDns4 = systemDns.filter { it.family == 4 }
        val systemDns6 = systemDns.filter { it.family == 6 }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (request.routes4.isNotEmpty()) {
                request.routes4.forEach { (a, p) -> builder.addRoute(a, p) }
            } else if (request.inet4.isNotEmpty()) {
                builder.addRoute("0.0.0.0", 0)
            }
            if (request.routes6.isNotEmpty()) {
                request.routes6.forEach { (a, p) -> builder.addRoute(a, p) }
            } else if (request.inet6.isNotEmpty()) {
                builder.addRoute("::", 0)
            }
            request.excludes4.forEach { (a, p) ->
                runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByName(a), p)) }
            }
            request.excludes6.forEach { (a, p) ->
                runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByName(a), p)) }
            }
            systemDns.forEach { c ->
                runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByAddress(c.bytes), c.prefix)) }
            }
        } else {
            if (request.routeRanges4.isNotEmpty()) {
                val ranges = BypassRoutes.parseCidrs(request.routeRanges4.map { "${it.first}/${it.second}" })
                BypassRoutes.subtract(ranges, systemDns4).forEach { c ->
                    builder.addRoute(c.toAddressString(), c.prefix)
                }
            } else if (request.inet4.isNotEmpty()) {
                if (systemDns4.isEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                } else {
                    BypassRoutes.allowedRoutesExcluding(systemDns4, 4).forEach { c ->
                        builder.addRoute(c.toAddressString(), c.prefix)
                    }
                }
            }
            if (request.routeRanges6.isNotEmpty()) {
                val ranges = BypassRoutes.parseCidrs(request.routeRanges6.map { "${it.first}/${it.second}" })
                BypassRoutes.subtract(ranges, systemDns6).forEach { c ->
                    builder.addRoute(c.toAddressString(), c.prefix)
                }
            } else if (request.inet6.isNotEmpty()) {
                if (systemDns6.isEmpty()) {
                    builder.addRoute("::", 0)
                } else {
                    BypassRoutes.allowedRoutesExcluding(systemDns6, 6).forEach { c ->
                        builder.addRoute(c.toAddressString(), c.prefix)
                    }
                }
            }
        }
    }
    if (routing.domains.isNotEmpty() || routing.cidrs.isNotEmpty()) {
        applyRouting(builder, routing, tunnelIpv6 = request.inet6.isNotEmpty())
    }
    applyLanternPackages(builder, routing)
    applyUnderlying(builder)
    val v4 = request.inet4.firstOrNull() ?: error(UiText.get(R.string.ui_dvizhok_ne_peredal_ipv4_adres))
    runCatching { tun?.close() }
    val pfd = builder.establish() ?: error(UiText.get(R.string.ui_android_ne_smog_sozdat_setevoy_interfeys))
    tun = pfd
    reconnectAttempt = 0
    hevOn = false
    CoreController.setTunReady(
        v4.first,
        dns = request.dnsServers.firstOrNull() ?: "172.19.0.2",
        mtu = request.mtu,
    )
    CoreController.log(UiText.get(R.string.ui_lantern_tun_sozdan_po_planu_dvizhka_mtu, request.mtu))
    pfd
}

internal fun FrameCraftVpnService.applyLanternPackages(builder: VpnService.Builder, routing: dev.framecraft.app.data.SplitTunnel) {
    val allowed = if (routing.mode == "include") {
        routing.packages.filter { it != packageName }.distinct()
    } else {
        emptyList()
    }
    if (allowed.isNotEmpty()) {
        allowed.forEach { pkg ->
            runCatching { builder.addAllowedApplication(pkg) }
                .onFailure { CoreController.log(UiText.get(R.string.ui_routing_prilozhenie_ne_naydeno, pkg)) }
        }
        return
    }
    runCatching { builder.addDisallowedApplication(packageName) }
    runCatching { builder.addDisallowedApplication("com.android.vending") }
    when (routing.mode) {
        "include" -> disallowAllApps(builder, allowSelf = false)
        "exclude" -> routing.packages.filter { it != packageName }.distinct().forEach { pkg ->
            runCatching { builder.addDisallowedApplication(pkg) }
        }
    }
}
