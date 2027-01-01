package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.os.ParcelFileDescriptor
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.PsiphonService
import dev.framecraft.app.connect.PsiphonSocksFront
import dev.framecraft.app.connect.PsiphonWarpBridge
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startPsiphonMode(cfg: dev.framecraft.app.data.AppConfig) {
    val session = synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
        baseSession
    }
    thread(name = "framecraft-psiphon", isDaemon = true) {
        var tunFd: ParcelFileDescriptor? = null
        var active = false
        try {
            CoreController.markConnecting("Psiphon", BaseModeCatalog.PSIPHON, "psiphon")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            val chainWarp = s.psiphonViaWarp
            val established = establishMozillaTun(
                cfg,
                "FrameCraft Psiphon",
                if (chainWarp) emptyList() else listOf("1.1.1.1", "8.8.8.8"),
            )
            val fd = established.getOrElse {
                error("Psiphon: ${it.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
            }
            tunFd = fd
            if (baseStale(session) || stopping || userStopped) {
                PsiphonService.stop()
                return@thread
            }
            var psiphonSettings = s
            if (chainWarp) {
                val warpPort = PsiphonWarpBridge.start(this, s, this).getOrElse {
                    error("Psiphon WARP: ${it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_kanal_ne_podnyalsya)}")
                }
                psiphonWarp = true
                psiphonSettings = s.copy(psiphonUpstreamProxy = "127.0.0.1:$warpPort")
                CoreController.log(UiText.get(R.string.ui_psiphon_kanal_warp_masque_socks_127_0_0_1, warpPort))
            }
            CoreController.log(UiText.get(R.string.ui_psiphon_zapusk_kanala))
            PsiphonService.connect(this, psiphonSettings) {}.getOrElse {
                error(it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_psiphon_podklyuchenie_ne_udalos))
            }
            if (baseStale(session) || stopping || userStopped) {
                PsiphonService.stop()
                return@thread
            }
            val socksPort = PsiphonService.socksPort()
            if (socksPort <= 0) error(UiText.get(R.string.ui_psiphon_socks_port_ne_poluchen))
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            val frontPort = PsiphonSocksFront.start(socksPort)
            val enginePort = if (frontPort > 0) frontPort else socksPort
            val started = startMozillaEngine(fd, enginePort, "psiphon", BASE_MTU, startStats = false)
            if (started.isFailure) {
                error("Psiphon: ${started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
            }
            active = true
            modeOn = true
            updateNotification(UiText.get(R.string.ui_psiphon_podklyuchen))
            CoreController.log(UiText.get(R.string.ui_mode_psiphon_podklyuchen_socks_127_0_0_1, socksPort))
            AutoProbe.run(s, socksPort)
            startPsiphonWatchdog(session)
        } catch (t: Throwable) {
            val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            PsiphonSocksFront.stop()
            PsiphonService.stop()
            stopPsiphonWarp()
            if (!baseStale(session) && !stopping && !userStopped) {
                fatal(if (message.startsWith("Psiphon")) message else "Psiphon: $message")
            }
        } finally {
            if (!active) {
                PsiphonSocksFront.stop()
                stopPsiphonWarp()
                tunFd?.let { cleanupNativeTun(it) }
            }
        }
    }
}

internal fun FrameCraftVpnService.startPsiphonWatchdog(session: Int) {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-psiphon-watch", isDaemon = true) {
        while (!stopping && modeOn && !baseStale(session) && hevOn) {
            if (!sleepQuietly(3000)) break
            if (!PsiphonService.isConnected()) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_psiphon_soedinenie_ostanovilos))
                break
            }
            val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
            if (!hevAlive) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_psiphon_soedinenie_ostanovilos))
                break
            }
            if (psiphonWarp) {
                val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull()
                val phase = status?.optString("phase").orEmpty()
                val errCode = status?.optString("errorCode").orEmpty().let { if (it == "null") "" else it }
                val errText = status?.optString("errorMessage").orEmpty().let { if (it == "null") "" else it }
                if (!PsiphonWarpBridge.isRunning() || status == null || phase == "error" || errCode.isNotBlank()) {
                    val why = listOf(errCode, errText, UiText.get(R.string.ui_warp_kanal_ostanovilsya))
                        .filter { it.isNotBlank() && it != "null" }.joinToString(" · ")
                    if (!stopping && !userStopped) fatal("Psiphon: $why")
                    break
                }
            }
        }
    }
}
