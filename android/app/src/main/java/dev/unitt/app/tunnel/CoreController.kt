package dev.unitt.app.tunnel

import android.content.Context
import android.provider.Settings
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

enum class PipelineStepState { IDLE, RUNNING, OK, ERROR }

data class PipelineStatus(
    val visible: Boolean = false,
    val config: PipelineStepState = PipelineStepState.IDLE,
    val provider: PipelineStepState = PipelineStepState.IDLE,
    val carrier: PipelineStepState = PipelineStepState.IDLE,
    val auth: PipelineStepState = PipelineStepState.IDLE,
    val tun: PipelineStepState = PipelineStepState.IDLE,
)

enum class LogSeverity { INFO, OK, WARN, ERROR }

data class LogEntry(
    val id: Long,
    val message: String,
    val severity: LogSeverity = LogSeverity.INFO,
    val count: Int = 1,
    val key: String = "",
    val lastAtMs: Long = 0L,
)

data class CoreState(
    val running: Boolean = false,
    val connected: Boolean = false,
    val ip: String = "",
    val dns: String = "",
    val mtu: Int = 1280,
    val error: String = "",
    val connectedSinceMs: Long = 0L,
    val activeProfileName: String = "",
    val activeCarrier: String = "",
    val activeProvider: String = "",
)

data class DiagStep(
    val name: String,
    val ok: Boolean,
    val durationMs: Long,
    val detail: String,
)

data class DiagResult(
    val running: Boolean = false,
    val steps: List<DiagStep> = emptyList(),
    val summary: String = "",
    val ok: Boolean? = null,
)

/** Runs the Go data plane as an executable from nativeLibraryDir. */
object CoreController {
    private var process: Process? = null
    private var coreStdin: java.io.BufferedWriter? = null
    private val stopped = AtomicBoolean(true)
    private var nextLogId = 1L

    /** Вызывается, когда ядро просит TURN-креды: VK_AUTH_REQUIRED|<hash>. */
    var onVkAuthRequired: ((String) -> Unit)? = null

    /** Вызывается, когда ядро в wg-режиме получило конфиг: WGCONF|<base64 ini>. */
    var onWgConf: ((String) -> Unit)? = null


    private val _state = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> = _state

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs

    private val _lastFatalError = MutableStateFlow<String?>(null)
    val lastFatalError: StateFlow<String?> = _lastFatalError

    private val _unreadErrors = MutableStateFlow(0)
    val unreadErrors: StateFlow<Int> = _unreadErrors

    /** Прогресс bootstrap Tor, -1 если не актуален. */
    private val _torProgress = MutableStateFlow(-1)
    val torProgress: StateFlow<Int> = _torProgress

    fun setTorProgress(pct: Int) {
        _torProgress.value = pct
        Telemetry.onBootstrap(pct)
    }

    private val _pipeline = MutableStateFlow(PipelineStatus())
    val pipeline: StateFlow<PipelineStatus> = _pipeline

    private val _diag = MutableStateFlow(DiagResult())
    val diag: StateFlow<DiagResult> = _diag

    /** Порт пира: сырой режим и direct берут rawPort, если задан. */
    fun peerPort(p: Profile): Int =
        if (p.server.rawPort != 0 && (p.mode == "raw" || p.carrier == "direct")) p.server.rawPort
        else p.server.port

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun clearUnreadErrors() {
        _unreadErrors.value = 0
    }

    fun dismissFatalError() {
        _lastFatalError.value = null
    }

    /** Показывает «Подключение…» до того, как ядро реально запущено (Tor стартует долго). */
    fun markConnecting(name: String, carrier: String) {
        _state.value = CoreState(
            running = true,
            activeProfileName = name,
            activeCarrier = carrier,
            activeProvider = "tor",
        )
    }

    fun setTunReady(ip: String, dns: String = "", mtu: Int = 0) {
        _pipeline.value = _pipeline.value.copy(tun = PipelineStepState.OK)
        // Tor-режим не печатает CONF|, поэтому «подключено» ставим здесь.
        _state.value = _state.value.copy(
            running = true,
            connected = true,
            ip = ip,
            dns = dns.ifBlank { _state.value.dns },
            mtu = if (mtu > 0) mtu else _state.value.mtu,
            error = "",
            connectedSinceMs = _state.value.connectedSinceMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
        )
        log("[OK] TUN поднят · $ip")
    }

    fun log(raw: String) {
        val clean = sanitize(raw)
        val sev = classify(clean)
        val key = normalizeKey(clean)
        val now = System.currentTimeMillis()
        synchronized(this) {
            val cur = _logs.value
            val i = cur.indexOfLast {
                it.key == key && now - it.lastAtMs <= 30_000 && it.severity == sev
            }
            val updated = if (i >= 0) {
                cur.toMutableList().also { list ->
                    val e = list[i]
                    list[i] = e.copy(count = e.count + 1, lastAtMs = now)
                }
            } else {
                (cur + LogEntry(id = nextLogId++, message = clean, severity = sev, key = key, lastAtMs = now))
                    .takeLast(300)
            }
            _logs.value = updated
            if (sev == LogSeverity.ERROR) {
                _unreadErrors.value = _unreadErrors.value + 1
            }
        }
    }

    /** Ключ для схлопывания: цифры, порты и адреса не создают новых строк. */
    private fun normalizeKey(s: String): String = s
        .replace(Regex("""\b\d+(?:\.\d+){1,3}(?::\d+)?\b"""), "#")
        .replace(Regex("""\b\d+\b"""), "#")

    private fun sanitize(s: String): String = s
        .replace(Regex("""(access_token|password|secretKey|secret|token|turn-pass|s3-secret|access|secret_key)=[^\s&|]+"""), "$1=***")

    private fun classify(s: String): LogSeverity = when {
        s.startsWith("ERR|") || s.contains("FATAL") || s.contains("FAIL") ||
            s.contains("DENIED:") || s.startsWith("[ERR]") -> LogSeverity.ERROR
        s.startsWith("CONF|") || s.startsWith("[OK]") || s.contains("connected ip=") -> LogSeverity.OK
        s.contains("WARN", ignoreCase = true) || s.contains("timeout", ignoreCase = true) -> LogSeverity.WARN
        else -> LogSeverity.INFO
    }

    fun generateWgKey(ctx: Context): Pair<String, String>? = runCatching {
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        val proc = ProcessBuilder(bin.absolutePath, "-genkey").redirectErrorStream(true).start()
        val line = proc.inputStream.bufferedReader().readLine().orEmpty()
        proc.waitFor()
        val parts = line.trim().split("|")
        if (parts.size < 3 || parts[0] != "WGKEY") return null
        parts[1] to parts[2]
    }.getOrNull()

    fun registerWarp(ctx: Context): String? = runCatching {
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        val proc = ProcessBuilder(bin.absolutePath, "-warp-register").redirectErrorStream(true).start()
        val line = proc.inputStream.bufferedReader().readLine().orEmpty()
        proc.waitFor()
        if (!line.startsWith("WGWARP|")) return null
        String(android.util.Base64.decode(line.substringAfter("WGWARP|").trim(), android.util.Base64.DEFAULT))
    }.getOrNull()

    fun buildCoreArgs(
        ctx: Context,
        p: Profile,
        listenPort: Int,
        logLevel: String,
        diag: Boolean = false,
        keepAliveSeconds: Int = 0,
        probeEnabled: Boolean = true,
        probeAuto: Boolean = true,
    ): List<String> {
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        val deviceId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "android"
        // WG возможен только поверх TURN/direct; для S3/WebRTC/room принудительно raw.
        val useWg = p.mode == "wg" && (p.carrier == "turn" || p.carrier == "direct")
        val useWarp = p.mode == "warp"
        val args = mutableListOf(
            bin.absolutePath,
            "-mode", if (useWarp) "warp" else if (useWg) "wg" else "raw",
            "-listen", "127.0.0.1:$listenPort",
            "-carrier", p.carrier,
            "-provider", p.provider,
            "-auth-mode", p.authMode,
            "-server", "${p.server.host}:${p.server.port}",
            "-invite", p.invite,
            "-obfs", p.obfs,
            "-wrap-salt", p.wrapSalt,
            "-workers", p.workers.toString(),
            "-transport", p.transport,
            "-device-id", deviceId,
            "-password-stdin",
            "-log-level", logLevel,
            "-dns-servers", dev.unitt.app.network.UnittNetworkHelper.dnsServers(ctx).joinToString(","),
        )
        if (p.server.rawPort > 0) args += listOf("-raw-port", p.server.rawPort.toString())
        if (keepAliveSeconds > 0) args += listOf("-keepalive", keepAliveSeconds.toString())
        if (!probeEnabled) args += listOf("-probe=false")
        if (!probeAuto) args += listOf("-probe-auto=false")
        if (diag) args += "-diag"
        if (useWg || useWarp) {
            args += listOf("-tun-sock", tunSockPath(ctx))
        }
        if (useWarp && p.warp.isNotBlank()) {
            args += listOf("-warp-config", p.warp)
        }
        if (p.jitsiRoom.isNotBlank()) args += listOf("-jitsi-room", p.jitsiRoom)
        if (p.turnUrls.isNotEmpty()) args += listOf("-turn-urls", p.turnUrls.joinToString(","))
        if (p.turnUser.isNotBlank()) args += listOf("-turn-user", p.turnUser)
        if (p.turnPass.isNotBlank()) args += listOf("-turn-pass", p.turnPass)
        if (p.s3.endpoint.isNotBlank()) {
            args += listOf(
                "-s3-endpoint", p.s3.endpoint,
                "-s3-region", p.s3.region,
                "-s3-bucket", p.s3.bucket,
                "-s3-prefix", p.s3.prefix,
                "-s3-access", p.s3.accessKey,
                "-s3-secret", p.s3.secretKey,
            )
        }
        if (p.room.url.isNotBlank()) {
            args += listOf("-room-url", p.room.url)
            if (p.room.roomId.isNotBlank()) args += listOf("-room-id", p.room.roomId)
            if (p.room.token.isNotBlank()) args += listOf("-room-token", p.room.token)
        }
        return args
    }

    fun start(
        ctx: Context,
        rawProfile: Profile,
        listenPort: Int,
        resetLogs: Boolean = true,
        onConf: (String, String, Int) -> Unit,
    ) {
        stop(preserveError = false)
        stopped.set(false)
        Telemetry.reset()
        ProbeRunner.reset()
        if (resetLogs) clearLogs()
        _lastFatalError.value = null

        val store = UnittStore(ctx)
        val cfg = store.load()
        val p = dev.unitt.app.data.ProfileCompat.sanitize(store.effectiveProfile(rawProfile, cfg))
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

        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        if (!bin.exists()) {
            val err = "Бинарник ядра libunitt.so не найден"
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
        if (p.vkAccessToken.isNotBlank()) pb.environment()["UNITT_VK_TOKEN"] = p.vkAccessToken
        if (p.maxToken.isNotBlank()) pb.environment()["UNITT_MAX_TOKEN"] = p.maxToken

        val modeLabel = when (p.mode) {
            "wg" -> " [wg]"
            "warp" -> " [warp]"
            else -> ""
        }
        log("[INFO] Запуск ядра: ${p.carrier}/${p.provider} -> ${p.server.host}:${peerPort(p)}$modeLabel")

        val proc = runCatching { pb.start() }.getOrElse {
            val err = "Не удалось запустить ядро: ${it.message}"
            _lastFatalError.value = err
            _pipeline.value = _pipeline.value.copy(provider = PipelineStepState.ERROR)
            _state.value = CoreState(error = err)
            log("[ERR] $err")
            return
        }
        process = proc

        runCatching {
            // stdin НЕ закрываем: ядро дальше читает TURN_CREDS|... (контур qWDTT).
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
                val errMsg = _state.value.error.ifBlank { "Ядро завершило работу" }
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

    /**
     * Счётчики ядра уходят в телеметрию и не попадают в лог: STAGE|worker
     * печатается каждые 10 с и иначе вытесняет полезные строки.
     */
    private fun handleTelemetry(line: String): Boolean {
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

    private fun markPipelineFailure(st: PipelineStatus): PipelineStatus = when {
        st.auth == PipelineStepState.RUNNING -> st.copy(auth = PipelineStepState.ERROR)
        st.carrier == PipelineStepState.RUNNING -> st.copy(carrier = PipelineStepState.ERROR)
        st.provider == PipelineStepState.RUNNING -> st.copy(provider = PipelineStepState.ERROR)
        st.tun == PipelineStepState.RUNNING -> st.copy(tun = PipelineStepState.ERROR)
        else -> st
    }

    fun runDiagnostics(ctx: Context, rawProfile: Profile) {
        val store = UnittStore(ctx)
        val cfg = store.load()
        val p = dev.unitt.app.data.ProfileCompat.sanitize(store.effectiveProfile(rawProfile, cfg))
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        if (!bin.exists()) {
            _diag.value = DiagResult(
                running = false,
                ok = false,
                summary = "libunitt.so не найден",
                steps = listOf(DiagStep("Ядро", false, 0, "Отсутствует libunitt.so")),
            )
            return
        }
        _diag.value = DiagResult(running = true, summary = "Проверка соединения…")
        Thread {
            val steps = mutableListOf<DiagStep>()
            var allOk = false
            var summary = ""
            try {
                val args = buildCoreArgs(ctx, p, 9000, "info", diag = true)
                val pb = ProcessBuilder(args)
                pb.redirectErrorStream(true)
                pb.environment()["HOME"] = ctx.filesDir.absolutePath
                if (p.vkAccessToken.isNotBlank()) pb.environment()["UNITT_VK_TOKEN"] = p.vkAccessToken
                if (p.maxToken.isNotBlank()) pb.environment()["UNITT_MAX_TOKEN"] = p.maxToken
                val proc = pb.start()
                runCatching {
                    proc.outputStream.bufferedWriter().use { w ->
                        w.write(p.server.password)
                        w.write("\n")
                        w.flush()
                    }
                }
                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                while (true) {
                    val line = reader.readLine() ?: break
                    log(line)
                    if (line.startsWith("DIAG|")) {
                        val parts = line.split("|", limit = 5)
                        val stage = parts.getOrNull(1).orEmpty()
                        val status = parts.getOrNull(2).orEmpty()
                        val ms = parts.getOrNull(3)?.removeSuffix("ms")?.toLongOrNull() ?: 0L
                        val detail = parts.getOrNull(4).orEmpty()
                        when (stage) {
                            "carrier", "auth" -> {
                                val title = if (stage == "carrier") "Провайдер и канал (${p.carrier}/${p.provider})" else "Авторизация на сервере"
                                val ok = status == "OK"
                                steps.add(DiagStep(title, ok, ms, detail))
                                _diag.value = DiagResult(running = true, steps = steps.toList())
                            }
                            "done" -> {
                                allOk = status == "OK"
                                summary = if (allOk) "Соединение полностью работоспособно (${ms} мс)" else detail
                            }
                        }
                    } else if (line.startsWith("ERR|")) {
                        summary = line.removePrefix("ERR|")
                    }
                }
                val code = proc.waitFor()
                if (summary.isBlank()) {
                    summary = if (code == 0) "Диагностика завершена" else "Ошибка диагностики (код $code)"
                }
                if (code == 0 && steps.isNotEmpty() && steps.all { it.ok }) allOk = true
            } catch (e: Exception) {
                summary = e.message ?: "Ошибка запуска диагностики"
            }
            _diag.value = DiagResult(
                running = false,
                steps = steps,
                summary = summary,
                ok = allOk,
            )
        }.start()
    }

    fun stop(preserveError: Boolean = false) {
        stopped.set(true)
        runCatching { coreStdin?.close() }
        coreStdin = null
        val old = process
        process = null
        if (old != null) {
            // Дожидаемся выхода до старта нового ядра: иначе старый процесс
            // держит 127.0.0.1:9000 и новые TURN-аллокации упираются в квоту.
            runCatching { old.destroy() }
            runCatching { old.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) }
            runCatching { old.destroyForcibly() }
        }
        val prevErr = if (preserveError) _state.value.error else ""
        _state.value = CoreState(error = prevErr)
        _torProgress.value = -1
        ProbeRunner.reset()
        if (!preserveError) {
            _pipeline.value = PipelineStatus()
        }
    }

    fun isRunning(): Boolean = process?.isAlive == true

    /** Докинуть строку в stdin ядра (TURN_CREDS|...). */
    fun feedLine(line: String) {
        runCatching {
            coreStdin?.write(line)
            coreStdin?.write("\n")
            coreStdin?.flush()
        }
    }

    // Голое имя abstract-сокета. Go-ядро слушает его как "@name", Android
    // подключается с Namespace.ABSTRACT — как в qWDTT (TunFdBridge.kt).
    fun tunSockPath(ctx: Context): String = "unitt_tun_${android.os.Process.myUid()}"

    /**
     * Отдаёт TUN-fd ядру через LocalSocket (SCM_RIGHTS). Ядро слушает сокет
     * (как в qWDTT), Android подключается. Возвращает false, если fd не ушёл:
     * тогда показывать «подключено» нельзя — трафик пойдёт в никуда.
     */
    fun serveTunFd(sockPath: String, fd: android.os.ParcelFileDescriptor): Boolean {
        val name = sockPath.removePrefix("@")
        repeat(50) {
            var client: android.net.LocalSocket? = null
            try {
                client = android.net.LocalSocket()
                client.connect(
                    android.net.LocalSocketAddress(
                        name,
                        android.net.LocalSocketAddress.Namespace.ABSTRACT,
                    ),
                )
                client.setFileDescriptorsForSend(arrayOf(fd.fileDescriptor))
                client.outputStream.write(1)
                client.outputStream.flush()
                log("[OK] TUN-fd отдан ядру")
                return true
            } catch (_: Exception) {
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    log("[ERR] TUN-fd прерван")
                    return false
                }
            } finally {
                runCatching { client?.close() }
            }
        }
        log("[ERR] TUN-fd не доставлен ядру за 10 с")
        return false
    }
}
