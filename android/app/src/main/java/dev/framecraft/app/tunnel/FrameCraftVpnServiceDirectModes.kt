package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import java.io.File
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startDirectMode(cfg: dev.framecraft.app.data.AppConfig, mode: String) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    val label = ModeSecrets.loadAwgConfig(this)?.label?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_avto_warp)
    thread(name = "framecraft-$mode", isDaemon = true) {
        try {
            CoreController.markConnecting(label, mode, "warp")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            val custom = ModeSecrets.loadAwgConfig(this)
            val identity = ModeSecrets.loadWarpIdentity(this)?.takeIf { it.isValid() }
                ?: if (custom != null) {
                    WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
                } else {
                    CoreController.log(UiText.get(R.string.ui_mode_poluchenie_klyucha_warp))
                    val enrolled = WarpEngine.enroll(this, android.os.Build.MODEL ?: "Android")
                        .getOrElse { error(UiText.get(R.string.ui_avto_warp_982192, it.message ?: UiText.get(R.string.ui_registratsiya_ne_udalas))) }
                    ModeSecrets.saveWarpIdentity(this, enrolled)
                    enrolled
                }
            if (baseStale(session)) return@thread
            dev.framecraft.app.connect.WarpBackgroundScan.maybeStart(this, s)
            val payload = DirectModeConfigBuilder.build(
                identity,
                custom,
                s,
                BaseModeCatalog.AUTOWARP,
                dev.framecraft.app.connect.WarpEndpoints.load(this),
                dev.framecraft.app.connect.ModeSecrets.loadWarpScanProfile(this),
            )
            val netKey = runCatching {
                dev.framecraft.app.base.autopilot.AutopilotAnalyzer.networkKey(this, !dev.framecraft.app.base.BaseSmartPicker.isWifi(this))
            }.getOrDefault("default")
            payload.put("networkKey", netKey)
            payload.put("phaseCachePath", java.io.File(filesDir, "warp_phase_cache.json").absolutePath)
            val endpoint = payload.optString("endpoint")
            val address = payload.optString("addressV4", "172.16.0.2").substringBefore('/').ifBlank { "172.16.0.2" }
            val v6 = payload.optString("addressV6").takeIf { it.isNotBlank() }
            val mtu = payload.optInt("mtu", 1280).coerceIn(576, 1500)
            val customDns = custom?.dns
                ?.filter { v6 != null || !it.contains(':') }
                ?.takeIf { it.isNotEmpty() }
            val dns = customDns ?: BaseModeCatalog.dnsServersFor(s.warpDnsPreset)
            val fd = openModeTun("FrameCraft $label", address, v6, dns, mtu, cfg, allowSelf = true, ipv6 = v6 != null)
            if (fd == null) {
                if (!baseStale(session)) failDirectOrHybrid(mode, UiText.get(R.string.ui_tun_ne_podnyalsya, label))
                return@thread
            }
            tun = fd
            onTunUp()
            if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
            if (baseStale(session)) return@thread
            val sock = CoreController.tunSockPath(this)
            var lastTx = 0L
            var lastRx = 0L
            var lastStatAt = 0L
            var lastLogAt = 0L
            var handshakeOk = false
            var phaseText = UiText.get(R.string.ui_faza_0)
            var endpointSeen = endpoint
            val handshakeSeen = java.util.concurrent.atomic.AtomicBoolean(false)
            val started = WarpEngine.startDirect(this, payload.toString(), sock) { line ->
                when {
                    line.startsWith("STATS|") -> {
                        val fields = line.removePrefix("STATS|").split(' ').mapNotNull { part ->
                            val i = part.indexOf('=')
                            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
                        }.toMap()
                        val tx = fields["tx"]?.toLongOrNull() ?: 0L
                        val rx = fields["rx"]?.toLongOrNull() ?: 0L
                        val hs = fields["hs"]?.toLongOrNull() ?: 0L
                        if (hs > 0) {
                            handshakeOk = true
                            handshakeSeen.set(true)
                        }
                        val now = System.currentTimeMillis()
                        val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
                        val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                        val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                        lastTx = tx
                        lastRx = rx
                        lastStatAt = now
                        Telemetry.onTorBytes(tx, rx)
                        if (handshakeOk) ProbeRunner.onEngineStats(true, downMbps = down, upMbps = up)
                        if (now - lastLogAt >= 10_000L) {
                            lastLogAt = now
                            CoreController.log(
                                UiText.get(R.string.ui_mode_obrabotka_tx_rx, label, tx, rx, if (handshakeOk) "handshake OK" else "handshake…", phaseText, endpointSeen),
                            )
                        }
                    }
                    line.startsWith("HANDSHAKE|") -> {
                        handshakeOk = true
                        handshakeSeen.set(true)
                        CoreController.log(UiText.get(R.string.ui_mode_rukopozhatie_ok, label))
                        ProbeRunner.onEngineStats(true)
                    }
                    line.startsWith("PHASE|") -> {
                        val parts = line.split('|')
                        phaseText = UiText.get(R.string.ui_faza, parts.getOrNull(1).orEmpty())
                        endpointSeen = parts.getOrNull(2).orEmpty().ifBlank { endpointSeen }
                        CoreController.log("[mode] $label: $phaseText · $endpointSeen")
                    }
                    line.startsWith("OK|") -> CoreController.log("[mode] $label: ${line.removePrefix("OK|")}")
                    line.startsWith("LOG|") -> CoreController.log("[mode] $label: ${line.removePrefix("LOG|")}")
                    else -> CoreController.log("[mode] $label: $line")
                }
            }
            if (started.isFailure) {
                if (!baseStale(session)) failDirectOrHybrid(mode, "$label: ${started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_modul_ne_zapustilsya)}")
                return@thread
            }
            if (!CoreController.serveTunFd(sock, fd) { !WarpEngine.isRunning() }) {
                val detail = WarpEngine.lastDirectOutput()
                WarpEngine.stop()
                if (!baseStale(session)) {
                    failDirectOrHybrid(mode, UiText.get(R.string.ui_tun_fd_ne_doshel_do_modulya, label) + if (detail.isNotBlank()) " · $detail" else "")
                }
                return@thread
            }
            if (stopping || baseStale(session)) {
                WarpEngine.stop()
                return@thread
            }
            CoreController.log(UiText.get(R.string.ui_mode_ozhidanie_rukopozhatiya, label, endpoint))
            val handshakeDeadline = System.currentTimeMillis() + 18_000L
            while (!handshakeSeen.get() && System.currentTimeMillis() < handshakeDeadline &&
                !stopping && !baseStale(session) && WarpEngine.isRunning()
            ) {
                sleepQuietly(200L)
            }
            if (stopping || baseStale(session)) {
                WarpEngine.stop()
                return@thread
            }
            if (!handshakeSeen.get()) {
                val detail = WarpEngine.lastDirectOutput()
                WarpEngine.stop()
                failDirectOrHybrid(mode, UiText.get(R.string.ui_net_rukopozhatiya, label) + if (detail.isNotBlank()) " · $detail" else "")
                return@thread
            }
            modeOn = true
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            CoreController.setTunReady(address, dns.firstOrNull().orEmpty(), mtu)
            updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, label))
            CoreController.log(UiText.get(R.string.ui_mode_podklyuchen, label, endpointSeen, address))
            AutoProbe.run(s)
            watchdog = thread(name = "framecraft-mode-watch", isDaemon = true) {
                while (!stopping && modeOn && !baseStale(session) && WarpEngine.isRunning()) {
                    if (!sleepQuietly(1500)) break
                }
                if (!stopping && !baseStale(session) && !userStopped && modeOn && !WarpEngine.isRunning()) {
                    fatal(UiText.get(R.string.ui_ostanovilsya, label))
                }
            }
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            CoreController.log(UiText.get(R.string.ui_mode_oshibka, label, message))
            if (!baseStale(session)) failDirectOrHybrid(mode, "$label: $message")
        }
    }
}
