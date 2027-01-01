package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.Profile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

internal fun CoreController.startImpl(
    ctx: Context,
    rawProfile: Profile,
    listenPort: Int,
    resetLogs: Boolean,
    onConf: (String, String, Int) -> Unit,
) {
    stop(preserveError = false)
    stopped.set(false)
    Telemetry.reset()
    ProbeRunner.reset()
    if (resetLogs) clearLogs()
    _lastFatalError.value = null

    val store = FrameCraftStore(ctx)
    val cfg = store.load()
    val p = dev.framecraft.app.data.ProfileCompat.sanitize(store.effectiveProfile(rawProfile, cfg))
    val showPipeline = cfg.settings.connectionPipelineEnabled

    _state.value = CoreState(
        running = true,
        activeProfileName = p.name.ifBlank { p.server.host },
        activeCarrier = p.carrier,
        activeProvider = p.provider,
    )
    _pipeline.value = PipelineStatus(
        visible = showPipeline,
        config = PipelineStepState.OK,
        provider = PipelineStepState.RUNNING,
    )

    val bin = File(ctx.applicationInfo.nativeLibraryDir, "libframecraft.so")
    if (!bin.exists()) {
        val err = UiText.get(R.string.ui_binarnik_yadra_libframecraft_so_ne_nayden)
        _lastFatalError.value = err
        _pipeline.value = _pipeline.value.copy(provider = PipelineStepState.ERROR)
        _state.value = CoreState(error = err)
        log("[ERR] $err")
        return
    }

    val args = buildCoreArgs(
        ctx, p, listenPort, cfg.settings.logLevel,
        keepAliveSeconds = cfg.settings.keepAliveSeconds,
        probeEnabled = cfg.settings.probeEnabled,
        probeAuto = cfg.settings.autoProbeAfterConnect,
    )
    val pb = ProcessBuilder(args)
    pb.redirectErrorStream(true)
    pb.environment()["HOME"] = ctx.filesDir.absolutePath
    if (p.vkAccessToken.isNotBlank()) pb.environment()["FRAMECRAFT_VK_TOKEN"] = p.vkAccessToken
    if (p.maxToken.isNotBlank()) pb.environment()["FRAMECRAFT_MAX_TOKEN"] = p.maxToken

    log(UiText.get(R.string.ui_info_zapusk_yadra, p.carrier, p.provider, p.server.host, peerPort(p), if (p.mode == "wg") " [wg]" else ""))

    val proc = runCatching { pb.start() }.getOrElse {
        val err = UiText.get(R.string.ui_ne_udalos_zapustit_yadro, it.message)
        _lastFatalError.value = err
        _pipeline.value = _pipeline.value.copy(provider = PipelineStepState.ERROR)
        _state.value = CoreState(error = err)
        log("[ERR] $err")
        return
    }
    process = proc

    runCatching {
        val w = proc.outputStream.bufferedWriter()
        w.write(p.server.password)
        w.write("\n")
        w.flush()
        coreStdin = w
    }

    Thread {
        val reader = BufferedReader(InputStreamReader(proc.inputStream))
        try {
            while (!stopped.get()) {
                val line = reader.readLine() ?: break
                if (handleTelemetry(line)) continue
                log(line)
                ProbeRunner.onCoreLine(line)
                when {
                    line.startsWith("VK_AUTH_REQUIRED|") -> {
                        onVkAuthRequired?.invoke(line.substringAfter("VK_AUTH_REQUIRED|").trim())
                    }
                    line.startsWith("WGCONF|") -> {
                        _pipeline.value = _pipeline.value.copy(
                            provider = PipelineStepState.OK,
                            carrier = PipelineStepState.OK,
                            auth = PipelineStepState.OK,
                        )
                        onWgConf?.invoke(line.substringAfter("WGCONF|").trim())
                    }
                    line.startsWith("STAGE|carrier") -> {
                        _pipeline.value = _pipeline.value.copy(
                            provider = PipelineStepState.RUNNING,
                            carrier = PipelineStepState.RUNNING,
                        )
                    }
                    line.startsWith("STAGE|auth") -> {
                        _pipeline.value = _pipeline.value.copy(
                            provider = PipelineStepState.OK,
                            carrier = PipelineStepState.OK,
                            auth = PipelineStepState.RUNNING,
                        )
                    }
                    line.startsWith("CONF|") -> {
                        val parts = line.split("|")
                        if (parts.size >= 4) {
                            val ip = parts[1]
                            val dns = parts[2]
                            val mtu = parts[3].toIntOrNull() ?: 1280
                            _pipeline.value = _pipeline.value.copy(
                                provider = PipelineStepState.OK,
                                carrier = PipelineStepState.OK,
                                auth = PipelineStepState.OK,
                                tun = PipelineStepState.RUNNING,
                            )
                            _state.value = _state.value.copy(
                                running = true,
                                connected = true,
                                ip = ip,
                                dns = dns,
                                mtu = mtu,
                                error = "",
                                connectedSinceMs = System.currentTimeMillis(),
                            )
                            onConf(ip, dns, mtu)
                        }
                    }
                    line.startsWith("ERR|") || line.contains("DENIED:") || line.contains("FATAL") -> {
                        val msg = line.removePrefix("ERR|").trim()
                        _lastFatalError.value = msg
                        _state.value = _state.value.copy(error = msg)
                        _pipeline.value = markPipelineFailure(_pipeline.value)
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (!stopped.get()) {
            val errMsg = _state.value.error.ifBlank { UiText.get(R.string.ui_yadro_zavershilo_rabotu) }
            _lastFatalError.value = errMsg
            _pipeline.value = markPipelineFailure(_pipeline.value)
            _state.value = _state.value.copy(
                running = false,
                connected = false,
                error = errMsg,
                connectedSinceMs = 0L,
            )
        }
    }.start()
}

internal fun handleTelemetry(line: String): Boolean {
    if (!line.startsWith("STAGE|")) return false
    if (line.startsWith("STAGE|worker|")) {
        val parts = line.removePrefix("STAGE|worker|").split("|")
        val index = parts.getOrNull(0)?.toIntOrNull() ?: return true
        val up = parts.firstOrNull { it.startsWith("up=") }?.removePrefix("up=")?.toLongOrNull() ?: 0L
        val down = parts.firstOrNull { it.startsWith("down=") }?.removePrefix("down=")?.toLongOrNull() ?: 0L
        Telemetry.onWorker(index, up, down)
        return true
    }
    if (line.startsWith("STAGE|disp|ready=")) {
        val raw = line.substringAfter("STAGE|disp|ready=")
        val ready = raw.substringBefore('/').toIntOrNull() ?: return true
        val planned = raw.substringAfter('/', "").toIntOrNull() ?: ready
        Telemetry.onWorkers(ready, planned)
        return true
    }
    if (line.startsWith("STAGE|dtls|handshake")) {
        val sent = Regex("sent=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val recv = Regex("recv=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        Telemetry.onDtls(sent, recv)
        return true
    }
    if (line.startsWith("STAGE|wg|relay up/down")) return true
    return false
}

internal fun markPipelineFailure(st: PipelineStatus): PipelineStatus = when {
    st.auth == PipelineStepState.RUNNING -> st.copy(auth = PipelineStepState.ERROR)
    st.carrier == PipelineStepState.RUNNING -> st.copy(carrier = PipelineStepState.ERROR)
    st.provider == PipelineStepState.RUNNING -> st.copy(provider = PipelineStepState.ERROR)
    st.tun == PipelineStepState.RUNNING -> st.copy(tun = PipelineStepState.ERROR)
    else -> st
}
