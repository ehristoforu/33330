package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.Profile
import dev.framecraft.app.xray.XrayLogRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

object CoreController {
    internal var process: Process? = null
    internal var coreStdin: java.io.BufferedWriter? = null
    internal val stopped = AtomicBoolean(true)
    private var nextLogId = 1L

    var onVkAuthRequired: ((String) -> Unit)? = null

    var onWgConf: ((String) -> Unit)? = null


    internal val _state = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> = _state

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs

    internal val _lastFatalError = MutableStateFlow<String?>(null)
    val lastFatalError: StateFlow<String?> = _lastFatalError

    private val _unreadErrors = MutableStateFlow(0)
    val unreadErrors: StateFlow<Int> = _unreadErrors

    private val _torProgress = MutableStateFlow(-1)
    val torProgress: StateFlow<Int> = _torProgress

    fun setTorProgress(pct: Int) {
        _torProgress.value = pct
        Telemetry.onBootstrap(pct)
    }

    internal val _pipeline = MutableStateFlow(PipelineStatus())
    val pipeline: StateFlow<PipelineStatus> = _pipeline

    internal val _diag = MutableStateFlow(DiagResult())
    val diag: StateFlow<DiagResult> = _diag

    fun peerPort(p: Profile): Int =
        if (p.server.rawPort != 0 && (p.mode == "raw" || p.carrier == "direct")) p.server.rawPort
        else p.server.port

    fun clearLogs() {
        _logs.value = emptyList()
        _unreadErrors.value = 0
    }

    fun clearUnreadErrors() {
        _unreadErrors.value = 0
    }

    fun dismissFatalError() {
        _lastFatalError.value = null
    }

    fun markConnecting(name: String, carrier: String, provider: String = "") {
        _state.value = CoreState(
            running = true,
            activeProfileName = name,
            activeCarrier = carrier,
            activeProvider = provider,
        )
    }

    fun beginPipeline(
        visible: Boolean,
        provider: PipelineStepState = PipelineStepState.RUNNING,
        carrier: PipelineStepState = PipelineStepState.IDLE,
        auth: PipelineStepState = PipelineStepState.IDLE,
        tun: PipelineStepState = PipelineStepState.IDLE,
    ) {
        _pipeline.value = PipelineStatus(
            visible = visible,
            config = if (visible) PipelineStepState.OK else PipelineStepState.IDLE,
            provider = provider,
            carrier = carrier,
            auth = auth,
            tun = tun,
        )
    }

    fun updatePipeline(
        provider: PipelineStepState? = null,
        carrier: PipelineStepState? = null,
        auth: PipelineStepState? = null,
        tun: PipelineStepState? = null,
    ) {
        _pipeline.value = _pipeline.value.copy(
            provider = provider ?: _pipeline.value.provider,
            carrier = carrier ?: _pipeline.value.carrier,
            auth = auth ?: _pipeline.value.auth,
            tun = tun ?: _pipeline.value.tun,
        )
    }

    fun failPipeline() {
        _pipeline.value = markPipelineFailure(_pipeline.value)
    }

    fun setTunReady(ip: String, dns: String = "", mtu: Int = 0) {
        _pipeline.value = _pipeline.value.copy(tun = PipelineStepState.OK)
        _state.value = _state.value.copy(
            running = true,
            connected = true,
            ip = ip,
            dns = dns.ifBlank { _state.value.dns },
            mtu = if (mtu > 0) mtu else _state.value.mtu,
            error = "",
            connectedSinceMs = _state.value.connectedSinceMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
        )
        log(UiText.get(R.string.ui_ok_tun_podnyat, ip))
    }

    fun log(raw: String) {
        val trimmedRaw = raw.trimStart()
        val xrayLine = trimmedRaw.startsWith("[xray]", ignoreCase = true) || trimmedRaw.startsWith("[ray]", ignoreCase = true)
        val clean = sanitizeLog(if (xrayLine) XrayLogRedactor.redact(raw) else raw)
        val sev = classifyLog(clean)
        val cat = classifyLogCategory(clean)
        val key = normalizeLogKey(clean)
        val now = System.currentTimeMillis()
        synchronized(this) {
            val cur = _logs.value
            val i = cur.indexOfLast {
                it.key == key && now - it.lastAtMs <= 30_000 && it.severity == sev && it.category == cat
            }
            val updated = if (i >= 0) {
                cur.toMutableList().also { list ->
                    val e = list.removeAt(i)
                    list.add(e.copy(count = e.count + 1, lastAtMs = now))
                }
            } else {
                (cur + LogEntry(
                        id = nextLogId++,
                        message = clean,
                        severity = sev,
                        category = cat,
                        key = key,
                        atMs = now,
                        lastAtMs = now,
                    )).takeLast(400)
            }
            _logs.value = updated
            if (sev == LogSeverity.ERROR) {
                _unreadErrors.value = _unreadErrors.value + 1
            }
        }
    }


    fun stop(preserveError: Boolean = false) {
        stopped.set(true)
        runCatching { coreStdin?.close() }
        coreStdin = null
        val old = process
        process = null
        if (old != null) {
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

    fun feedLine(line: String) {
        runCatching {
            coreStdin?.write(line)
            coreStdin?.write("\n")
            coreStdin?.flush()
        }
    }

    fun tunSockPath(ctx: Context): String = "framecraft_tun_${android.os.Process.myUid()}"


    internal fun classifyCategory(s: String): LogCategory = classifyLogCategory(s)

    fun buildCoreArgs(
        ctx: Context,
        p: Profile,
        listenPort: Int,
        logLevel: String,
        diag: Boolean = false,
        keepAliveSeconds: Int = 0,
        probeEnabled: Boolean = true,
        probeAuto: Boolean = true,
    ): List<String> = buildCoreArgsImpl(
        ctx, p, listenPort, logLevel, diag, keepAliveSeconds, probeEnabled, probeAuto,
    )

    fun start(
        ctx: Context,
        rawProfile: Profile,
        listenPort: Int,
        resetLogs: Boolean = true,
        onConf: (String, String, Int) -> Unit,
    ) = startImpl(ctx, rawProfile, listenPort, resetLogs, onConf)

    fun runDiagnostics(ctx: Context, rawProfile: Profile) =
        runDiagnosticsImpl(ctx, rawProfile)

    fun serveTunFd(
        sockPath: String,
        fd: android.os.ParcelFileDescriptor,
        isCancelled: () -> Boolean = { false },
    ): Boolean = serveTunFdImpl(sockPath, fd, isCancelled)
}
