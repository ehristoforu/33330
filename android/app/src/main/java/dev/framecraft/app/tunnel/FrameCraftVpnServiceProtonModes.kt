package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ProtonConfigBuilder
import dev.framecraft.app.connect.ProtonProbe
import dev.framecraft.app.connect.ProtonProtocol
import dev.framecraft.app.connect.ProtonServer
import dev.framecraft.app.connect.ProtonService
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startProtonMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-proton", isDaemon = true) {
        try {
            CoreController.markConnecting("Proton", BaseModeCatalog.PROTON, "proton")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            CoreController.log(UiText.get(R.string.ui_mode_proton_sessiya_i_servery_free))
            val cache = ProtonService.ensureFresh(this)
                .getOrElse { error("Proton: ${it.message ?: UiText.get(R.string.ui_sessiya_ne_sozdana)}") }
            if (baseStale(session)) return@thread
            val candidates = ProtonService.serverCandidates(cache, s)
            if (candidates.isEmpty()) error(UiText.get(R.string.ui_proton_net_serverov_free))
            val variants = ProtonConfigBuilder.protocols(s.protonProtocol)
            val clientKey = ProtonService.ensureClientKey(this)
                .getOrElse { error("Proton: ${it.message ?: UiText.get(R.string.ui_sertifikat_ne_poluchen)}") }
            if (baseStale(session)) return@thread
            val probeProtocol = variants.first()
            val probePorts = listOf(ProtonConfigBuilder.effectivePort(s), 443).distinct()
            val probeTargets = candidates.flatMap { candidate -> probePorts.map { candidate to it } }
            var picked: ProtonServer? = null
            var pickedProtocol: ProtonProtocol? = null
            var pickedPort: Int? = null
            CoreController.log(
                UiText.get(R.string.ui_mode_proton_podbor_ip_serverov_porty, candidates.size, probePorts.joinToString("/"), probeProtocol.label),
            )
            val payloads = probeTargets.map { (candidate, port) ->
                ProtonConfigBuilder.build(candidate, clientKey, s, probeProtocol, portOverride = port)
            }
            val hit = ProtonProbe.probeMany(this, payloads, timeoutMs = 3000L, concurrency = 12) {
                stopping || baseStale(session)
            }.getOrNull()
            if (stopping || baseStale(session)) return@thread
            if (hit != null) {
                val target = probeTargets.getOrNull(hit.index)
                if (target != null) {
                    picked = target.first
                    pickedProtocol = probeProtocol
                    pickedPort = target.second
                    CoreController.log(
                        UiText.get(R.string.ui_mode_proton_otklik_ms, target.first.cleanName, target.first.exitCountry, hit.rttMs, probeProtocol.label, target.second),
                    )
                }
            }
            val server = picked ?: error(UiText.get(R.string.ui_proton_net_podhodyaschih_serverov))
            val firstProtocol = pickedProtocol ?: variants.first()
            val selectedPort = pickedPort ?: ProtonConfigBuilder.effectivePort(s)
            ProtonService.markServerOk(server.id)
            CoreController.log(
                UiText.get(R.string.ui_mode_proton_nagruzka, server.cleanName, server.city, server.exitCountry, server.load),
            )
            val orderedVariants = listOf(firstProtocol) + variants.filter { it != firstProtocol }
            val attempts = buildList {
                orderedVariants.forEach { add(it to selectedPort) }
                ProtonConfigBuilder.attemptPorts(s)
                    .filter { it != selectedPort }
                    .forEach { port -> add(firstProtocol to port) }
            }
            val label = "Proton · ${server.cleanName}"
            val address = ProtonConfigBuilder.ADDRESS_V4
            val v6 = ProtonConfigBuilder.addressV6(s)
            val dns = ProtonConfigBuilder.dnsServers(s)
            val mtu = ProtonConfigBuilder.mtu(s)
            val fd = openModeTun(
                "FrameCraft $label",
                address,
                v6.takeIf { it.isNotBlank() },
                dns,
                mtu,
                cfg,
                allowSelf = true,
                ipv6 = v6.isNotBlank(),
            )
            if (fd == null) {
                if (!baseStale(session)) fatal(UiText.get(R.string.ui_tun_ne_podnyalsya, label))
                return@thread
            }
            tun = fd
            onTunUp()
            if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
            if (baseStale(session)) return@thread
            val sock = CoreController.tunSockPath(this)
            var chosen: ProtonProtocol? = null
            var chosenPort = selectedPort
            var chosenEndpoint = ""
            var lastDetail = ""
            for ((index, attempt) in attempts.withIndex()) {
                if (stopping || baseStale(session)) return@thread
                val protocol = attempt.first
                val port = attempt.second
                val protocolLabel = "${protocol.label}:$port"
                val payload = ProtonConfigBuilder.build(server, clientKey, s, protocol, portOverride = port)
                val endpoint = payload.optString("endpoint")
                val handshakeSeen = java.util.concurrent.atomic.AtomicBoolean(false)
                var lastTx = 0L
                var lastRx = 0L
                var lastStatAt = 0L
                var lastLogAt = 0L
                var phaseText = UiText.get(R.string.ui_faza_0)
                var endpointSeen = endpoint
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
                                handshakeSeen.set(true)
                                ProbeRunner.onEngineStats(true)
                            }
                            val now = System.currentTimeMillis()
                            val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
                            val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                            val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                            lastTx = tx
                            lastRx = rx
                            lastStatAt = now
                            Telemetry.onTorBytes(tx, rx)
                            if (handshakeSeen.get() && dt > 0) {
                                ProbeRunner.onEngineStats(true, downMbps = down, upMbps = up)
                            }
                            if (now - lastLogAt >= 10_000L) {
                                lastLogAt = now
                                CoreController.log(
                                    UiText.get(R.string.ui_mode_obrabotka_tx_rx, label, tx, rx, protocolLabel, phaseText, endpointSeen),
                                )
                            }
                        }
                        line.startsWith("HANDSHAKE|") -> {
                            handshakeSeen.set(true)
                            ProbeRunner.onEngineStats(true)
                        }
                        line.startsWith("PHASE|") -> {
                            val parts = line.split('|')
                            phaseText = UiText.get(R.string.ui_faza, parts.getOrNull(1).orEmpty())
                            endpointSeen = parts.getOrNull(2).orEmpty().ifBlank { endpointSeen }
                        }
                        line.startsWith("OK|") -> CoreController.log("[mode] $label: ${line.removePrefix("OK|")}")
                        line.startsWith("LOG|") -> CoreController.log("[mode] $label: ${line.removePrefix("LOG|")}")
                        else -> CoreController.log("[mode] $label: $line")
                    }
                }
                if (started.isFailure) {
                    lastDetail = started.exceptionOrNull()?.message.orEmpty()
                    CoreController.log(UiText.get(R.string.ui_mode_ne_zapustilsya, label, protocolLabel, lastDetail))
                    continue
                }
                if (!CoreController.serveTunFd(sock, fd) { !WarpEngine.isRunning() }) {
                    lastDetail = WarpEngine.lastDirectOutput()
                    WarpEngine.stop()
                    CoreController.log(UiText.get(R.string.ui_mode_tun_fd_ne_doshel, label, protocolLabel))
                    break
                }
                CoreController.log(UiText.get(R.string.ui_mode_ozhidanie_rukopozhatiya_c31fb9, label, protocolLabel, endpoint))
                val waitMs = if (index == 0) 8000L else 4000L
                val deadline = System.currentTimeMillis() + waitMs
                while (!handshakeSeen.get() && System.currentTimeMillis() < deadline &&
                    !stopping && !baseStale(session) && WarpEngine.isRunning()
                ) {
                    sleepQuietly(200L)
                }
                if (handshakeSeen.get()) {
                    chosen = protocol
                    chosenPort = port
                    chosenEndpoint = endpointSeen
                    break
                }
                lastDetail = WarpEngine.lastDirectOutput()
                WarpEngine.stop()
                if (stopping || baseStale(session)) return@thread
                val next = attempts.getOrNull(index + 1)?.let { "${it.first.label}:${it.second}" } ?: UiText.get(R.string.ui_varianty_zakonchilis)
                CoreController.log(UiText.get(R.string.ui_mode_bez_rukopozhatiya, label, protocolLabel, next))
            }
            if (stopping || baseStale(session)) {
                WarpEngine.stop()
                return@thread
            }
            val connected = chosen
            if (connected == null) {
                ProtonService.markServerFailed(server.id)
                fatal(UiText.get(R.string.ui_net_rukopozhatiya, label) + if (lastDetail.isNotBlank()) " · $lastDetail" else "")
                return@thread
            }
            modeOn = true
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            CoreController.setTunReady(address, dns.first(), mtu)
            updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, label))
            CoreController.log(UiText.get(R.string.ui_mode_podklyuchen_46d324, label, connected.label, chosenPort, chosenEndpoint, address))
            AutoProbe.run(cfg.settings)
            watchdog = thread(name = "framecraft-proton-watch", isDaemon = true) {
                while (!stopping && modeOn && !baseStale(session) && WarpEngine.isRunning()) {
                    if (!sleepQuietly(1500)) break
                }
                if (!stopping && !baseStale(session) && !userStopped && modeOn && !WarpEngine.isRunning()) {
                    fatal(UiText.get(R.string.ui_ostanovilsya, label))
                }
            }
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            CoreController.log(UiText.get(R.string.ui_mode_proton_oshibka, message))
            if (!baseStale(session)) fatal("Proton: $message")
        }
    }
}
