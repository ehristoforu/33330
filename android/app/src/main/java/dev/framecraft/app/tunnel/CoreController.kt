package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.provider.Settings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.xray.XrayLogRedactor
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

enum class LogCategory(val title: String) {
    CONNECTION(UiText.get(R.string.ui_soedinenie)),
    NETWORK(UiText.get(R.string.ui_set)),
    CARRIER("Carrier"),
    DNS("DNS"),
    TOR("Tor"),
    BASE("Base"),
    AETHER("Aether"),
    XRAY("Ray"),
    TGPROXY(UiText.get(R.string.ui_tg_servis)),
    SCAN(UiText.get(R.string.ui_skaner)),
    SPEED(UiText.get(R.string.ui_skorost)),
    ROUTING(UiText.get(R.string.ui_marshrutizatsiya)),
    PROBE(UiText.get(R.string.ui_proba)),
    CORE(UiText.get(R.string.ui_yadro)),
    SYSTEM(UiText.get(R.string.ui_obschee)),
}

data class LogEntry(
    val id: Long,
    val message: String,
    val severity: LogSeverity = LogSeverity.INFO,
    val category: LogCategory = LogCategory.SYSTEM,
    val count: Int = 1,
    val key: String = "",
    val atMs: Long = 0L,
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

object CoreController {
    private var process: Process? = null
    private var coreStdin: java.io.BufferedWriter? = null
    private val stopped = AtomicBoolean(true)
    private var nextLogId = 1L

    var onVkAuthRequired: ((String) -> Unit)? = null

    var onWgConf: ((String) -> Unit)? = null


    private val _state = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> = _state

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs

    private val _lastFatalError = MutableStateFlow<String?>(null)
    val lastFatalError: StateFlow<String?> = _lastFatalError

    private val _unreadErrors = MutableStateFlow(0)
    val unreadErrors: StateFlow<Int> = _unreadErrors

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
        val clean = sanitize(if (xrayLine) XrayLogRedactor.redact(raw) else raw)
        val sev = classify(clean)
        val cat = classifyCategory(clean)
        val key = normalizeKey(clean)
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

    private fun normalizeKey(s: String): String = s
        .replace(Regex("""\b\d+(?:\.\d+){1,3}(?::\d+)?\b"""), "#")
        .replace(Regex("""\b(?:127\.0\.0\.1|localhost):\d+\b"""), "loopback:#")
        .replace(Regex("""\b\d+\b"""), "#")

    private fun sanitize(s: String): String = s
        .replace(
            Regex("""(?i)(access_token|password|secretKey|secret|token|key_token|max_token|socks_pass|socks_user|turn-pass|s3-secret|access|secret_key|api[_-]?key)=([^\s&|]+)"""),
            "$1=***",
        )
        .replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]+"""), "$1***")
        .replace(Regex("""(?i)([?&](?:token|key|password|pass|secret)=)[^&\s]+"""), "$1***")

    private fun classify(s: String): LogSeverity {
        val lower = s.lowercase()
        return when {
            s.startsWith("ERR|") || s.startsWith("[ERR]") || s.contains("FATAL") ||
                s.contains("DENIED:") || lower.contains(UiText.get(R.string.ui_oshibka_de6012)) || lower.contains("error") ||
                lower.contains("failed") || lower.contains(UiText.get(R.string.ui_otklonen)) || lower.contains(UiText.get(R.string.ui_otklonen_d70625)) ||
                lower.contains(UiText.get(R.string.ui_ne_udalos)) || lower.contains(UiText.get(R.string.ui_ne_zapustilsya)) -> LogSeverity.ERROR
            s.startsWith("CONF|") || s.startsWith("[OK]") || s.startsWith("WGCONF|") ||
                s.contains("connected ip=") || lower.contains(UiText.get(R.string.ui_gotov)) || lower.contains("ready") ||
                lower.contains(UiText.get(R.string.ui_podklyuchen_0e62f5)) || lower.contains(UiText.get(R.string.ui_podklyuchen_a34455)) || lower.contains(UiText.get(R.string.ui_uspeshno)) ||
                lower.contains(UiText.get(R.string.ui_zapuschen_6f442f)) -> LogSeverity.OK
            s.contains("WARN", ignoreCase = true) || lower.contains("timeout") ||
                lower.contains(UiText.get(R.string.ui_taymaut)) || lower.contains(UiText.get(R.string.ui_perepodklyuch)) || lower.contains("retry") ||
                lower.contains(UiText.get(R.string.ui_ne_otvechaet)) || lower.contains(UiText.get(R.string.ui_preduprezhd)) -> LogSeverity.WARN
            else -> LogSeverity.INFO
        }
    }

    internal fun classifyCategory(s: String): LogCategory {
        val trimmed = s.trim()
        val lower = trimmed.lowercase()
        val tag = Regex("""^\[([a-zA-Z0-9_\-]+)]""").find(trimmed)?.groupValues?.get(1)?.lowercase().orEmpty()
        val dnsTags = setOf("dnstt", "vaydns", "slipstream", "masterdns", "cottendns", "soar", "slipnet")
        val carrierTags = setOf(
            "openflux", "openfluxkey", "olcrtc", "csqtt", "mrtt", "qwdtt", "wdttplus", "freeturn",
            "s3bypass", "aivpn", "sstp", "tots", "jorey",
        )
        return when {
            tag == "probe" || trimmed.startsWith("PROBE|") -> LogCategory.PROBE
            tag == "dns" || tag in dnsTags || lower.contains(UiText.get(R.string.ui_dns_profil)) -> LogCategory.DNS
            tag == "tor" || lower.startsWith("[err] tor") -> LogCategory.TOR
            tag == "base" || tag == "mode" || lower.startsWith("[err] base") || lower.startsWith("[err] mode") -> LogCategory.BASE
            tag == "aether" || lower.startsWith("[err] aether") -> LogCategory.AETHER
            tag == "xray" || tag == "ray" || lower.startsWith("[err] xray") || lower.startsWith("[err] ray") -> LogCategory.XRAY
            tag == "tg" || tag == "tgproxy" || tag == "tgsource" -> LogCategory.TGPROXY
            tag == "scan" || tag == "scanner" -> LogCategory.SCAN
            tag == "speed" -> LogCategory.SPEED
            tag == "routing" || tag == "route" -> LogCategory.ROUTING
            tag == "carrier" || tag in carrierTags -> LogCategory.CARRIER
            tag == "net" || tag == "lifecycle" || tag == "killswitch" || tag == "network" -> LogCategory.NETWORK
            tag == "ok" || tag == "info" || tag == "err" || tag == "warn" || tag == "diag" ||
                trimmed.startsWith("STAGE|") || trimmed.startsWith("CONF|") || trimmed.startsWith("WGCONF|") ||
                trimmed.startsWith("VK_AUTH_REQUIRED|") -> LogCategory.CONNECTION
            trimmed.startsWith("ERR|") || trimmed.startsWith("DIAG|") || trimmed.startsWith("STAGE|") ||
                trimmed.startsWith("FATAL") -> LogCategory.CONNECTION
            else -> LogCategory.CORE
        }
    }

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
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libframecraft.so")
        val deviceId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "android"
        val useWg = p.mode == "wg" && (p.carrier == "turn" || p.carrier == "direct")
        val args = mutableListOf(
            bin.absolutePath,
            "-mode", if (useWg) "wg" else "raw",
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
            "-dns-servers", dev.framecraft.app.network.FrameCraftNetworkHelper.dnsServers(ctx).joinToString(","),
        )
        if (p.server.rawPort > 0) args += listOf("-raw-port", p.server.rawPort.toString())
        if (keepAliveSeconds > 0) args += listOf("-keepalive", keepAliveSeconds.toString())
        if (!probeEnabled) args += listOf("-probe=false")
        if (!probeAuto) args += listOf("-probe-auto=false")
        if (diag) args += "-diag"
        if (useWg) {
            args += listOf("-tun-sock", tunSockPath(ctx))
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
        val store = FrameCraftStore(ctx)
        val cfg = store.load()
        val p = dev.framecraft.app.data.ProfileCompat.sanitize(store.effectiveProfile(rawProfile, cfg))
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libframecraft.so")
        if (!bin.exists()) {
            _diag.value = DiagResult(
                running = false,
                ok = false,
                summary = UiText.get(R.string.ui_libframecraft_so_ne_nayden),
                steps = listOf(DiagStep(UiText.get(R.string.ui_yadro), false, 0, UiText.get(R.string.ui_otsutstvuet_libframecraft_so))),
            )
            return
        }
        _diag.value = DiagResult(running = true, summary = UiText.get(R.string.ui_proverka_soedineniya))
        Thread {
            val steps = mutableListOf<DiagStep>()
            var allOk = false
            var summary = ""
            try {
                val args = buildCoreArgs(ctx, p, 9000, "info", diag = true)
                val pb = ProcessBuilder(args)
                pb.redirectErrorStream(true)
                pb.environment()["HOME"] = ctx.filesDir.absolutePath
                if (p.vkAccessToken.isNotBlank()) pb.environment()["FRAMECRAFT_VK_TOKEN"] = p.vkAccessToken
                if (p.maxToken.isNotBlank()) pb.environment()["FRAMECRAFT_MAX_TOKEN"] = p.maxToken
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
                                val title = if (stage == "carrier") UiText.get(R.string.ui_provayder_i_kanal, p.carrier, p.provider) else UiText.get(R.string.ui_avtorizatsiya_na_servere)
                                val ok = status == "OK"
                                steps.add(DiagStep(title, ok, ms, detail))
                                _diag.value = DiagResult(running = true, steps = steps.toList())
                            }
                            "done" -> {
                                allOk = status == "OK"
                                summary = if (allOk) UiText.get(R.string.ui_soedinenie_polnostyu_rabotosposobno_ms, ms) else detail
                            }
                        }
                    } else if (line.startsWith("ERR|")) {
                        summary = line.removePrefix("ERR|")
                    }
                }
                val code = proc.waitFor()
                if (summary.isBlank()) {
                    summary = if (code == 0) UiText.get(R.string.ui_diagnostika_zavershena) else UiText.get(R.string.ui_oshibka_diagnostiki_kod, code)
                }
                if (code == 0 && steps.isNotEmpty() && steps.all { it.ok }) allOk = true
            } catch (e: Exception) {
                summary = e.message ?: UiText.get(R.string.ui_oshibka_zapuska_diagnostiki)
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

    fun serveTunFd(
        sockPath: String,
        fd: android.os.ParcelFileDescriptor,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val name = sockPath.removePrefix("@")
        repeat(200) {
            if (isCancelled()) {
                log(UiText.get(R.string.ui_err_tun_fd_modul_ostanovilsya))
                return false
            }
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
                log(UiText.get(R.string.ui_ok_tun_fd_otdan_yadru))
                return true
            } catch (_: Exception) {
                if (isCancelled()) {
                    log(UiText.get(R.string.ui_err_tun_fd_modul_ostanovilsya))
                    return false
                }
                try {
                    Thread.sleep(50)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    log(UiText.get(R.string.ui_err_tun_fd_prervan))
                    return false
                }
            } finally {
                runCatching { client?.close() }
            }
        }
        log(UiText.get(R.string.ui_err_tun_fd_ne_dostavlen_yadru_za_10_s))
        return false
    }
}
