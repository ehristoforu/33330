package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseCatalog
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.RoutingPresets
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.baseStale(session: Int): Boolean = session != baseSession || stopping

internal fun FrameCraftVpnService.autoBaseStrategy(s: AppSettings, wifi: Boolean): BaseStrategy? {
    BaseStrategies.byId(this, AutopilotController.SYNTH_ID)
        ?.takeIf { it.enabled && it.args.isNotEmpty() && AutopilotAnalyzer.hasYoutubeFilter(it.command) }
        ?.let { return it }
    val isMobile = !wifi
    val cached = runCatching {
        val netKey = AutopilotAnalyzer.networkKey(this, isMobile)
        val isp = AutopilotAnalyzer.ispTag(this, isMobile)
        AutopilotController.cached(this, netKey, isp)
    }.getOrNull()
    if (cached != null && cached.args.isNotBlank() && AutopilotAnalyzer.hasYoutubeFilter(cached.args)) {
        return BaseStrategy(
            id = cached.strategyId.ifBlank { AutopilotController.SYNTH_ID },
            name = cached.label.ifBlank { UiText.get(R.string.ui_avto) },
            description = UiText.get(R.string.ui_kesh_avto, AutopilotAnalyzer.profileLabel(cached.tspuProfile)),
            tags = listOf("auto", "cache"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 300,
            args = BaseStrategies.splitArgs(cached.args),
        )
    }
    val stored = resolveBaseStrategy(BaseSmartPicker.storedId(s, wifi))
    if (stored != null) return stored
    val dynamic = runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
        ?.takeIf { it.enabled && it.args.isNotEmpty() }
    return dynamic ?: resolveBaseStrategy("preset-balanced")
}

internal fun FrameCraftVpnService.resolveBaseStrategy(id: String): BaseStrategy? {
    if (id.startsWith("cmd:")) {
        val cmd = id.removePrefix("cmd:").trim()
        return cmd.takeIf { it.isNotBlank() }?.let { BaseStrategies.custom(it) }
    }
    if (id.isBlank()) return null
    return BaseStrategies.byId(this, id) ?: BaseCatalog.byId(this, id)
}

internal fun FrameCraftVpnService.scheduleHybridEnroll(session: Int) {
    if (hybridEnrollStarted) return
    hybridEnrollStarted = true
    thread(name = "framecraft-hybrid-enroll", isDaemon = true) {
        CoreController.log(UiText.get(R.string.ui_mode_gibrid_poluchenie_klyucha_warp_v_fone))
        val enrolled = WarpEngine.enroll(this, Build.MODEL ?: "Android", 30000L).getOrNull()
        if (enrolled == null) {
            hybridEnrollStarted = false
            CoreController.log(UiText.get(R.string.ui_mode_gibrid_warp_ne_otvechaet_bazovyy_rezhim_bez))
            return@thread
        }
        ModeSecrets.saveWarpIdentity(this, enrolled)
        if (stopping || userStopped || baseStale(session)) return@thread
        val s = FrameCraftStore(this).load().settings
        if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpSplit) {
            val written = dev.framecraft.app.connect.HybridWarpConfig.write(this, s, enrolled)
            if (written) {
                CoreController.log(UiText.get(R.string.ui_mode_gibrid_klyuch_warp_poluchen_soedinenie_podk))
            }
        }
    }
}

internal fun FrameCraftVpnService.hybridWarpExtraArgs(
    cfg: dev.framecraft.app.data.AppConfig,
    session: Int,
    allowEnroll: Boolean = true,
): List<String> {
    val s = cfg.settings
    if (activeMode(s) != BaseModeCatalog.HYBRID || !s.hybridWarpSplit) return emptyList()
    if (baseStale(session)) return emptyList()
    val file = dev.framecraft.app.connect.HybridWarpConfig.file(this)
    val custom = ModeSecrets.loadAwgConfig(this)
    val saved = ModeSecrets.loadWarpIdentity(this)?.takeIf { it.isValid() }
    val identity = if (saved != null) {
        saved
    } else if (custom != null) {
        WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
    } else {
        if (!allowEnroll) {
            runCatching { file.delete() }
            return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
        }
        CoreController.log(UiText.get(R.string.ui_mode_gibrid_poluchenie_klyucha_warp))
        val enrolled = WarpEngine.enroll(this, Build.MODEL ?: "Android", 8000L)
            .getOrElse { err ->
                CoreController.log(UiText.get(R.string.ui_mode_gibrid_warp_ne_otvechaet, err.message ?: UiText.get(R.string.ui_oshibka_de6012)))
                return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
            }
        ModeSecrets.saveWarpIdentity(this, enrolled)
        enrolled
    }
    if (baseStale(session)) return emptyList()
    if (!dev.framecraft.app.connect.HybridWarpConfig.write(this, s, identity)) {
        CoreController.log(UiText.get(R.string.ui_mode_gibrid_ne_udalos_sohranit_konfig_warp))
    }
    return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
}

internal fun FrameCraftVpnService.directRoutingArgs(routing: dev.framecraft.app.data.SplitTunnel): List<String> {
    if (routing.domains.isEmpty()) return emptyList()
    val (rules, ruDomestic) = RoutingPresets.engineDomainRules(routing.domains)
    if (rules.isEmpty() && !ruDomestic) return emptyList()
    val args = mutableListOf<String>()
    if (rules.isNotEmpty()) args += listOf("--direct-domains", rules.joinToString(","))
    if (ruDomestic) args += "--direct-ru-domains"
    return args
}

internal fun FrameCraftVpnService.engineFeatureArgs(settings: dev.framecraft.app.data.AppSettings): List<String> {
    val args = mutableListOf<String>()
    if (settings.engineRaceGroups) args += "--race-groups"
    if (settings.engineHrr) args += "--hrr"
    if (settings.engineDnsNoFallback) args += "--dns-no-fallback"
    if (settings.blockIPv6) args += "--no-ipv6"
    if (settings.warpDnsPreset != "auto") {
        val servers = dev.framecraft.app.connect.DnsCatalog.optionalServersFor(settings.warpDnsPreset)
        if (servers.isNotEmpty()) args += listOf("--dns-servers", servers.joinToString(","))
        val doh = dev.framecraft.app.connect.DnsCatalog.dohFor(settings.warpDnsPreset)
        val dohIp = dev.framecraft.app.connect.DnsCatalog.dohIpFor(settings.warpDnsPreset)
        if (doh.isNotBlank() && dohIp.isNotBlank()) {
            args += listOf("--doh-url", doh, "--doh-ip", dohIp)
        }
    }
    if (settings.engineAiDnsIp.isNotBlank()) args += listOf("--ai-dns-ip", settings.engineAiDnsIp)
    if (settings.engineGameDnsIp.isNotBlank()) args += listOf("--game-dns-ip", settings.engineGameDnsIp)
    if (settings.engineYoutubeProxyIp.isNotBlank()) args += listOf("--youtube-proxy-ip", settings.engineYoutubeProxyIp)
    settings.engineDomainRules.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
        args += listOf("--domain-rule", it)
    }
    return args
}
