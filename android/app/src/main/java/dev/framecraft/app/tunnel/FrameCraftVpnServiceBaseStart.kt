package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startBase(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-base", isDaemon = true) {
        try {
            CoreController.markConnecting("Base", "base", "desync")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (baseStale(session)) return@thread
            BaseEngine.stop()
            if (!BaseEngine.available(this)) {
                failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_zagruzhen))
                return@thread
            }
            val s = cfg.settings
            val wifi = BaseSmartPicker.isWifi(this)
            val netLabel = BaseSmartPicker.networkLabel(wifi)
            val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
            val auto = s.baseAuto
            val storedId = BaseSmartPicker.storedId(s, wifi)
            val preferred = resolveBaseStrategy(storedId)?.let { st ->
                if (st.id == BaseMlAnalyzer.DYNAMIC_ID) {
                    runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
                        ?: resolveBaseStrategy(storedId)
                } else {
                    st
                }
            }
            val strategy = (if (auto) autoBaseStrategy(s, wifi) else null)
                ?: preferred
                ?: BaseStrategies.candidates(this).firstOrNull { it.enabled && it.args.isNotEmpty() }
            if (strategy == null) {
                failBaseOrHybrid(UiText.get(R.string.ui_net_podhodyaschih_strategiy))
                return@thread
            }
            if (baseStale(session)) return@thread
            if (auto) {
                CoreController.log(UiText.get(R.string.ui_base_avto_rezhim, strategy.label, netLabel))
                FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, strategy.id) }
            } else {
                CoreController.log(UiText.get(R.string.ui_base_zapusk_vruchnuyu, strategy.label, netLabel))
            }
            if (baseStale(session)) {
                BaseEngine.stop()
                return@thread
            }
            baseActiveId = strategy.id
            if (!auto && strategy.id != "cmd") {
                FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, strategy.id) }
            }
            CoreController.updatePipeline(
                provider = PipelineStepState.OK,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            if (s.tgProxyEnabled) {
                TgProxyService.start(this)
                CoreController.log(UiText.get(R.string.ui_base_telegram_servis_servis_zapuschen))
            }
            CoreController.updatePipeline(
                carrier = PipelineStepState.OK,
                auth = PipelineStepState.OK,
            )
            val hybridSplit = activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpSplit
            val warpArgs = hybridWarpExtraArgs(cfg, session, allowEnroll = false)
            if (hybridSplit && ModeSecrets.loadWarpIdentity(this)?.isValid() != true &&
                ModeSecrets.loadAwgConfig(this) == null
            ) {
                scheduleHybridEnroll(session)
            }
            if (baseStale(session)) {
                BaseEngine.stop()
                return@thread
            }
            openBaseTun(cfg, strategy, host, warpArgs)
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            CoreController.log(UiText.get(R.string.ui_base_oshibka_zapuska, message))
            if (!baseStale(session) && !userStopped) {
                BaseEngine.stop()
                failBaseOrHybrid("Base: $message")
            }
        }
    }
}

internal fun FrameCraftVpnService.openBaseTun(
    cfg: dev.framecraft.app.data.AppConfig,
    strategy: BaseStrategy,
    host: String,
    warpArgs: List<String> = emptyList(),
) {
    if (tun != null || stopping) return
    val builder = VpnService.Builder()
        .setSession("FrameCraft Base")
        .setMtu(BASE_MTU)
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
        failBaseOrHybrid("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
        return
    } ?: run {
        failBaseOrHybrid(UiText.get(R.string.ui_tun_establish_vernul_null))
        return
    }
    tun = fd
    onTunUp()
    if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
    if (stopping) return
    if (baseStale(baseWatchSession)) return
    val engineArgs = engineFeatureArgs(cfg.settings) + warpArgs + directRoutingArgs(routing)
    if (routing.domains.isNotEmpty()) {
        CoreController.log(UiText.get(R.string.ui_routing_base_domeny_napryamuyu, routing.domains.size))
    }
    val rc = runCatching {
        BaseEngine.startWithTun(this, strategy, strategy.sni.ifBlank { host }, fd, BASE_MTU, engineArgs)
    }.getOrElse {
        failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_zapustilsya, it.message ?: it.javaClass.simpleName))
        return
    }
    if (rc != 0) {
        failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_vernul_kod, rc))
        return
    }
    if (!BaseEngine.isRunning() || !BaseEngine.waitSocks(2500)) {
        BaseEngine.stop()
        if (!stopping) failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_otvetil))
        return
    }
    baseOn = true
    CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = BASE_MTU)
    updateNotification(UiText.get(R.string.ui_base_podklyuchen))
    CoreController.log(UiText.get(R.string.ui_base_tun_gotov, strategy.label))
    startBaseStats()
    startBaseWatchdog()
    AutoProbe.run(cfg.settings, dev.framecraft.app.base.BaseEngine.PORT)
}
