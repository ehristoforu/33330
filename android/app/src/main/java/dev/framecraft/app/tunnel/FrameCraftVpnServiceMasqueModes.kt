package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.connect.WarpEngine
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startMasqueMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-masque", isDaemon = true) {
        try {
            CoreController.markConnecting("MASQUE", "masque", "masque")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            if (!MasqueNativeEngine.ensureLoaded()) {
                if (!baseStale(session)) failMasqueOrHybrid(UiText.get(R.string.ui_masque_biblioteka_ne_zagruzhena))
                return@thread
            }
            CoreController.log(UiText.get(R.string.ui_mode_masque_podgotovka_profilya))
            val identity = WarpEngine.startMasque(this, android.os.Build.MODEL ?: "Android")
                .getOrElse { error(it.message ?: UiText.get(R.string.ui_registratsiya_ne_udalas)) }
            if (baseStale(session)) return@thread
            val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(identity) }.getOrNull().orEmpty()
            val (v4Raw, v6Raw) = WarpEngine.extractIdentityAddress(inspected.ifBlank { identity })
            val v4 = v4Raw.ifBlank { "172.16.0.2" }
            val v4Only = s.warpIpv4Only || v6Raw.isNullOrBlank()
            val v6 = if (v4Only) null else v6Raw
            val virtualDns = dev.framecraft.app.connect.MasqueSmartDns.usesVirtualDns(s)
            val dns = if (virtualDns) {
                if (v4Only) listOf("192.0.2.3") else listOf("192.0.2.3", "2001:db8:1111::3")
            } else {
                buildList {
                    add("1.1.1.1")
                    add("1.0.0.1")
                    if (!v4Only) {
                        add("2606:4700:4700::1111")
                        add("2606:4700:4700::1001")
                    }
                }
            }
            val fd = openModeTun("FrameCraft MASQUE", v4, v6, dns, 1280, cfg, virtualDns, nonBlocking = true, allowSelf = true, ipv6 = !v4Only)
            if (fd == null) {
                if (!baseStale(session)) failMasqueOrHybrid(UiText.get(R.string.ui_masque_tun_ne_podnyalsya))
                return@thread
            }
            tun = fd
            onTunUp()
            if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
            if (baseStale(session)) return@thread
            val masqueStarted = WarpEngine.startMasqueSession(this, fd.fd, this)
            if (masqueStarted.isFailure) {
                if (!baseStale(session)) failMasqueOrHybrid("MASQUE: ${masqueStarted.exceptionOrNull()?.message ?: UiText.get(R.string.ui_ne_zapustilsya)}")
                return@thread
            }
            if (stopping || baseStale(session)) {
                WarpEngine.stopMasque()
                return@thread
            }
            masqueSession = true
            modeOn = true
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            CoreController.setTunReady(v4, dns.first(), 1280)
            updateNotification(UiText.get(R.string.ui_masque_podklyuchen))
            CoreController.log(UiText.get(R.string.ui_mode_masque_transport, v4, s.masqueTransport))
            startMasqueStats(session)
            AutoProbe.runDirectDelayed(s)
            watchdog = thread(name = "framecraft-masque-watch", isDaemon = true) {
                while (!stopping && modeOn && !baseStale(session)) {
                    if (!sleepQuietly(3000)) break
                    if (stopping || baseStale(session) || !modeOn) break
                    val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull() ?: continue
                    val phase = status.optString("phase")
                    val errCode = status.optString("errorCode").let { if (it == "null") "" else it }
                    val errText = status.optString("errorMessage").let { if (it == "null") "" else it }
                    if (phase == "error" || errCode.isNotBlank()) {
                        val why = listOf(errCode, errText, UiText.get(R.string.ui_oshibka_de6012))
                            .filter { it.isNotBlank() }.joinToString(" · ")
                        failMasqueOrHybrid("MASQUE: $why")
                        break
                    }
                }
            }
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            CoreController.log(UiText.get(R.string.ui_mode_masque_oshibka, message))
            if (!baseStale(session)) failMasqueOrHybrid("MASQUE: $message")
        }
    }
}

internal fun FrameCraftVpnService.startMasqueStats(session: Int) {
    thread(name = "framecraft-masque-stats", isDaemon = true) {
        var lastTx = 0L
        var lastRx = 0L
        var lastStatAt = 0L
        var lastLogAt = 0L
        var lastProbeAt = 0L
        while (!stopping && modeOn && masqueSession && !baseStale(session)) {
            val interactive = screenInteractive()
            if (!sleepQuietly(if (interactive) 1000L else 5_000L)) return@thread
            val obj = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull() ?: continue
            val phase = obj.optString("phase").let { if (it == "null") "" else it }
            val tx = obj.optLong("txBytes")
            val rx = obj.optLong("rxBytes")
            val transport = obj.optString("transport").let { if (it == "null") "" else it }
            val dns = obj.optString("activeDnsProvider").let { if (it == "null") "" else it }
            val dnsMs = obj.optLong("dnsLatencyMs")
            val reconnects = obj.optLong("reconnectCount")
            val smartDns = obj.optLong("smartDnsQueries")
            val now = System.currentTimeMillis()
            val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
            val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
            val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
            lastTx = tx
            lastRx = rx
            lastStatAt = now
            val healthy = phase == "connected"
            Telemetry.onTorBytes(tx, rx)
            if (interactive && now - lastProbeAt >= 5000L) {
                lastProbeAt = now
                val detail = obj.optString("errorMessage").let { if (it == "null") "" else it }.ifBlank { obj.optString("errorCode").let { if (it == "null") "" else it } }
                if (healthy) {
                    ProbeRunner.onEngineStats(true, pingMs = dnsMs.takeIf { it > 0 }, downMbps = down, upMbps = up)
                } else if (detail.isNotBlank()) {
                    ProbeRunner.onEngineStats(false, detail = detail)
                }
            }
            if (interactive && now - lastLogAt >= 10_000L) {
                lastLogAt = now
                CoreController.log(
                    UiText.get(R.string.ui_mode_masque_obrabotka_tx_rx_faza_transport_dns_m, tx, rx, phase, transport, dns, dnsMs, reconnects, smartDns),
                )
            }
        }
    }
}
