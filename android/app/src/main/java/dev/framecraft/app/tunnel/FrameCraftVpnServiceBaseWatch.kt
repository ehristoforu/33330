package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseCatalog
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseProbe
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startBaseStats() {
    thread(name = "framecraft-base-stats", isDaemon = true) {
        var lastLogAt = 0L
        while (!stopping && baseOn) {
            val interactive = screenInteractive()
            if (!sleepQuietly(if (interactive) 1000L else 5_000L)) return@thread
            val json = BaseEngine.statsJson()
            if (json.isBlank()) continue
            Telemetry.onBaseStats(json)
            runCatching { AutopilotController.observeEngineStats(this, json) }
            val now = System.currentTimeMillis()
            if (interactive && now - lastLogAt >= 10_000L) {
                lastLogAt = now
                val o = runCatching { org.json.JSONObject(json) }.getOrNull()
                if (o != null) {
                    CoreController.log(
                        UiText.get(R.string.ui_base_obrabotka_tx_rx_tcp_udp_doh_smart_dns_ai_de, o.optLong("txBytes"), o.optLong("rxBytes"), o.optLong("activeTcp"), o.optLong("totalTcp"), o.optLong("totalUdp"), o.optLong("dohQueries"), o.optLong("dnsFallback"), o.optLong("smartSynths"), o.optLong("aiProxyDead"), o.optLong("observedGgc"), o.optLong("quicDropped"), o.optLong("cascadeFails")),
                    )
                }
            }
        }
    }
}

internal fun FrameCraftVpnService.startBaseWatchdog() {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-base-watch", isDaemon = true) {
        var lastProbe = 0L
        var socksFails = 0
        val session = baseWatchSession
        while (!stopping && baseOn && !baseStale(session)) {
            if (!sleepQuietly(if (screenInteractive()) 4000 else 15_000)) return@thread
            if (stopping || !baseOn || baseStale(session)) break
            val s = FrameCraftStore(this).load().settings
            val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
            val socksOk = BaseEngine.isRunning() && BaseEngine.waitSocks(900)
            if (!socksOk) {
                socksFails++
                if (socksFails >= 2) {
                    CoreController.log(UiText.get(R.string.ui_base_socks_ne_otvechaet_6e4ed3))
                    if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpFallback) {
                        if (hybridFallback(UiText.get(R.string.ui_socks_ne_otvechaet))) break
                    }
                    if (s.baseAuto && rotateBaseStrategy(UiText.get(R.string.ui_socks_ne_otvechaet))) {
                        socksFails = 0
                        lastProbe = System.currentTimeMillis()
                        continue
                    }
                    if (!hybridFallback(UiText.get(R.string.ui_socks_ne_otvechaet))) reconnectBase(UiText.get(R.string.ui_base_socks_ne_otvechaet))
                    break
                }
                continue
            }
            socksFails = 0
            if (networkDown) {
                lastProbe = System.currentTimeMillis()
                continue
            }
            val now = System.currentTimeMillis()
            if (now - lastProbe < if (screenInteractive()) 12_000 else 30_000) continue
            lastProbe = now
            val probeStarted = System.currentTimeMillis()
            val download = BaseProbe.download(host, timeoutMs = 3500)
            val probeMs = System.currentTimeMillis() - probeStarted
            if (download.ok) {
                ProbeRunner.onEngineStats(true, pingMs = probeMs)
                continue
            }
            val why = BaseDiagnostics.errorLabel(download.errorKind)
            ProbeRunner.onEngineStats(false, detail = why)
            CoreController.log(UiText.get(R.string.ui_base_proverka_ne_proshla_b, why, download.bytes))
            if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpFallback) {
                if (hybridFallback(UiText.get(R.string.ui_proverka_ne_proshla, why))) break
            }
            if (s.baseAuto) {
                if (System.currentTimeMillis() - baseRotateFailedAt < 60_000L) {
                    continue
                }
                if (rotateBaseStrategy("$host: $why")) {
                    baseRotateFailedAt = 0L
                    lastProbe = System.currentTimeMillis()
                    continue
                }
                baseRotateFailedAt = System.currentTimeMillis()
                if (!hybridFallback(UiText.get(R.string.ui_rotatsiya_ne_udalas, why))) reconnectBase(UiText.get(R.string.ui_avto_rotatsiya_ne_udalas, why))
            } else {
                if (!hybridFallback(UiText.get(R.string.ui_proverka_ne_proshla, why))) reconnectBase(UiText.get(R.string.ui_proverka_ne_proshla, why))
            }
            break
        }
    }
}

internal fun FrameCraftVpnService.rotateBaseStrategy(reason: String): Boolean {
    if (stopping || baseRotating) return false
    val session = baseWatchSession
    if (baseStale(session)) return false
    baseRotating = true
    try {
        val s = FrameCraftStore(this).load().settings
        val wifi = BaseSmartPicker.isWifi(this)
        val netLabel = BaseSmartPicker.networkLabel(wifi)
        val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
        val stored = BaseSmartPicker.storedId(s, wifi)
        val currentId = baseActiveId.ifBlank { resolveBaseStrategy(stored)?.id.orEmpty() }
        val dynamic = runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
        val own = (listOfNotNull(dynamic) + BaseStrategies.candidates(this))
            .filter { it.id != currentId && it.enabled && it.args.isNotEmpty() }
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<BaseStrategy> { AutopilotAnalyzer.hasYoutubeFilter(it.command) }
                    .thenByDescending { it.weight },
            )
            .take(8)
        val reserves = BaseCatalog.reserveCandidates(this)
            .filter { it.id != currentId && it.id !in own.map { ownStrategy -> ownStrategy.id } }
        val alternatives = own + reserves
        CoreController.log(UiText.get(R.string.ui_base_avto_pereklyuchenie, reason))
        BaseEngine.stop()
        val tunFd = tun
        val loadedCfg = FrameCraftStore(this).load()
        val warpArgs = hybridWarpExtraArgs(loadedCfg, session, allowEnroll = false)
        val featureArgs = engineFeatureArgs(loadedCfg.settings)
        for (alt in alternatives) {
            if (baseStale(session)) return false
            val started = if (baseOn && tunFd != null) {
                runCatching {
                    BaseEngine.startWithTun(this, alt, alt.sni.ifBlank { host }, tunFd, BASE_MTU, featureArgs + warpArgs)
                }.getOrDefault(-1) == 0
            } else {
                BaseEngine.start(this, alt, alt.sni.ifBlank { host }) == 0
            }
            if (!started) continue
            if (!BaseEngine.waitSocks(2500) || baseStale(session)) {
                BaseEngine.stop()
                if (baseStale(session)) return false
                continue
            }
            val download = BaseProbe.download(host, timeoutMs = 3500)
            if (download.ok && !baseStale(session)) {
                baseActiveId = alt.id
                baseRotateFailedAt = 0L
                FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, alt.id) }
                CoreController.log(UiText.get(R.string.ui_base_avto_vybrana_b, alt.label, download.bytes, netLabel))
                QuickTileService.requestSync(this)
                return true
            }
            CoreController.log(UiText.get(R.string.ui_base_avto_propusk, alt.label, BaseDiagnostics.errorLabel(download.errorKind)))
            BaseEngine.stop()
        }
        val prev = if (currentId.isNotBlank()) resolveBaseStrategy(currentId) else null
        if (prev != null && !baseStale(session)) {
            val started = if (baseOn && tunFd != null) {
                runCatching {
                    BaseEngine.startWithTun(this, prev, prev.sni.ifBlank { host }, tunFd, BASE_MTU, featureArgs + warpArgs)
                }.getOrDefault(-1) == 0
            } else {
                BaseEngine.start(this, prev, prev.sni.ifBlank { host }) == 0
            }
            if (started && BaseEngine.waitSocks(2500) && !baseStale(session)) {
                CoreController.log(UiText.get(R.string.ui_base_avto_ostavlena, prev.label))
                baseRotateFailedAt = System.currentTimeMillis()
                QuickTileService.requestSync(this)
                return true
            }
            BaseEngine.stop()
        }
        BaseEngine.stop()
        baseRotateFailedAt = System.currentTimeMillis()
        return false
    } finally {
        baseRotating = false
    }
}

internal fun FrameCraftVpnService.reconnectBase(reason: String) {
    if (stopping || userStopped || reconnecting) return
    reconnecting = true
    CoreController.log(UiText.get(R.string.ui_base_perepodklyuchenie, reason))
    stopTunnel(preserveError = false)
    scheduleReconnect(reason, fast = true)
    reconnecting = false
}
