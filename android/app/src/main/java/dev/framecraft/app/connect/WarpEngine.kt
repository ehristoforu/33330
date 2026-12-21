package dev.framecraft.app.connect

import android.content.Context
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object WarpEngine {
    private val lock = Any()
    @Volatile
    private var process: Process? = null

    fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libframecraft_modes.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun enroll(context: Context, deviceName: String = android.os.Build.MODEL ?: "Android", timeoutMs: Long = 18000L): Result<WarpIdentity> =
        runCatching {
            val bin = binary(context)
            if (!bin.isFile) error("модуль режимов не установлен")
            val proc = ProcessBuilder(bin.absolutePath, "-action", "enroll-warp")
                .redirectErrorStream(false)
                .start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-enroll-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-enroll-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                error("истекло время ожидания")
            }
            outReader.join(1500)
            errReader.join(1500)
            val out = outBuf.toString()
            val err = errBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val identity = WarpIdentity.fromJson(text)
            if (proc.exitValue() != 0 || identity == null || !identity.isValid()) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                error(msg?.takeIf { it.isNotBlank() } ?: "не удалось получить ключ WARP")
            }
            identity
        }

    fun startDirect(context: Context, configJson: String, tunSock: String, onLine: (String) -> Unit): Result<Unit> =
        runCatching {
            val bin = binary(context)
            if (!bin.isFile) error("модуль режимов не установлен")
            stop()
            val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
            val cfg = File(dir, "direct-${System.currentTimeMillis()}.json")
            cfg.writeText(configJson, Charsets.UTF_8)
            val proc = ProcessBuilder(bin.absolutePath, "-action", "run-direct", "-config", cfg.absolutePath, "-tun-sock", tunSock)
                .redirectErrorStream(true)
                .start()
            synchronized(lock) { process = proc }
            Thread({
                try {
                    proc.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isNotBlank()) onLine(line)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { cfg.delete() }
                }
            }, "framecraft-warp-log").apply { isDaemon = true }.start()
        }

    fun probeAwg(context: Context, configJson: String, timeoutMs: Long = 4200L): Result<Long> = runCatching {
        val bin = binary(context)
        if (!bin.isFile) error("модуль режимов не установлен")
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "probe-${System.currentTimeMillis()}.json")
        cfg.writeText(configJson, Charsets.UTF_8)
        try {
            val proc = ProcessBuilder(
                bin.absolutePath,
                "-action",
                "probe-awg",
                "-config",
                cfg.absolutePath,
                "-timeout-ms",
                timeoutMs.toString(),
            ).redirectErrorStream(false).start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = thread(name = "framecraft-probe-out", isDaemon = true) {
                runCatching { outBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }
            val errReader = thread(name = "framecraft-probe-err", isDaemon = true) {
                runCatching { errBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }
            if (!proc.waitFor(timeoutMs + 3000L, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                error("истекло время ожидания")
            }
            outReader.join(1000)
            errReader.join(1000)
            val out = outBuf.toString()
            val err = errBuf.toString()
            val text = out.lines().lastOrNull { it.trim().startsWith("{") } ?: out.trim()
            val obj = runCatching { JSONObject(text) }.getOrNull()
            if (proc.exitValue() != 0 || obj == null || !obj.optBoolean("ok", false)) {
                val msg = runCatching { JSONObject(err.trim().lines().last()).optString("error") }.getOrNull()
                    ?: obj?.optString("error").orEmpty()
                error(msg.ifBlank { "AWG не ответил" })
            }
            obj.optLong("rttMs", 0L)
        } finally {
            runCatching { cfg.delete() }
        }
    }

    fun isRunning(): Boolean = process?.isAlive == true

    fun startMasque(
        context: Context,
        deviceName: String = android.os.Build.MODEL ?: "Android",
    ): Result<String> = runCatching {
        if (!MasqueNativeEngine.ensureLoaded()) error("библиотека MASQUE не загружена")
        val saved = ModeSecrets.loadMasqueIdentity(context)
        if (!saved.isNullOrBlank()) {
            val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(saved) }.getOrNull()
            if (isInspectOk(inspected)) return@runCatching saved
        }
        val reply = runCatching { MasqueNativeEngine.nativeRegisterFree(deviceName) }.getOrNull()
            ?: error("регистрация MASQUE не ответила")
        val obj = runCatching { JSONObject(reply) }.getOrNull() ?: error("некорректный ответ регистрации")
        if (!obj.optBoolean("ok", false)) {
            error(obj.optString("error").ifBlank { "регистрация MASQUE отклонена" })
        }
        val identity = obj.optString("identityJson")
        if (identity.isBlank()) error("сервер не вернул профиль MASQUE")
        ModeSecrets.saveMasqueIdentity(context, identity)
        identity
    }

    fun isInspectOk(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return runCatching { JSONObject(raw).optBoolean("ok", false) }.getOrDefault(false)
    }

    fun buildMasqueConfig(
        settings: dev.framecraft.app.data.AppSettings,
        identityJson: String,
        transportOverride: String = "",
    ): String {
        val ipv4Only = settings.warpIpv4Only || extractIdentityAddress(identityJson).second.isNullOrBlank()
        val requested = transportOverride.ifBlank { settings.masqueTransport }
        val transport = when (requested) {
            "http2" -> "http2"
            else -> "http3"
        }
        val sni = settings.masqueSni.trim().ifBlank { "consumer-masque.cloudflareclient.com" }
        val endpoint = BaseModeCatalog.endpointFor(settings)
        val (epV4, epV6) = sanitizeMasqueEndpoint(endpoint)
        val dnsUrl = BaseModeCatalog.dnsUrlFor(settings.warpDnsPreset)
        val obj = JSONObject()
            .put("transport", transport)
            .put("tlsFingerprint", "chrome155")
            .put("congestionControl", "bbr3")
            .put("ipPolicy", if (ipv4Only) "ipv4_only" else "auto")
            .put("mtu", 1280)
            .put("allowLan", false)
            .put("sni", sni)
        if (epV4 != null) obj.put("customEndpointV4", epV4)
        if (epV6 != null) obj.put("customEndpointV6", epV6)
        if (dnsUrl.isNotBlank()) {
            obj.put("dnsMode", "full_custom")
            obj.put("dnsPreset", "custom")
            obj.put("customDnsEndpoint", dnsUrl)
        } else {
            obj.put("dnsMode", "standard")
        }
        return obj.toString()
    }

    fun extractIdentityAddress(identityJson: String): Pair<String, String?> {
        val root = runCatching { JSONObject(identityJson) }.getOrNull()
            ?: return "172.16.0.2" to null
        val v4 = root.optString("ipv4").substringBefore('/').ifBlank {
            root.optJSONObject("interface")?.optJSONObject("addresses")?.optString("v4").orEmpty().substringBefore('/')
        }.ifBlank { "172.16.0.2" }
        val v6 = root.optString("ipv6").substringBefore('/').ifBlank {
            root.optJSONObject("interface")?.optJSONObject("addresses")?.optString("v6").orEmpty().substringBefore('/')
        }.takeIf { it.contains(':') }
        return v4 to v6
    }

    fun sanitizeMasqueEndpoint(raw: String): Pair<String?, String?> {
        val ep = raw.trim()
        if (ep.isEmpty()) return null to null
        if (ep.startsWith("[")) {
            val close = ep.indexOf(']')
            if (close > 1) {
                val host = ep.substring(1, close)
                val tail = ep.substring(close + 1)
                if (tail.isEmpty() || tail == ":443") return null to host
            }
            return null to null
        }
        val colons = ep.count { it == ':' }
        if (colons > 1) return null to ep
        if (colons == 1) {
            val host = ep.substringBefore(':').trim()
            val port = ep.substringAfter(':').trim()
            return if (port == "443" && host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) host to null else null to null
        }
        return if (ep.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) ep to null else null to null
    }

    fun startMasqueSession(
        context: Context,
        tunFd: Int,
        callback: MasqueServiceCallback,
        timeoutMs: Long = 8000L,
    ): Result<String> = runCatching {
        val identity = startMasque(context).getOrThrow()
        val settings = dev.framecraft.app.data.FrameCraftStore(context).load().settings
        val transports = when (settings.masqueTransport) {
            "http2" -> listOf("http2")
            "http3" -> listOf("http3")
            else -> listOf("http3", "http2")
        }
        var lastError = ""
        for (transport in transports) {
            runCatching { MasqueNativeEngine.nativeStopSession() }
            val cfg = buildMasqueConfig(settings, identity, transport)
            val rc = MasqueNativeEngine.nativeStartSession(identity, cfg, tunFd, callback)
            if (rc != MasqueNativeEngine.START_OK) {
                lastError = "MASQUE не запустился (код $rc)"
                continue
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            var transportError = ""
            while (System.currentTimeMillis() < deadline) {
                val status = runCatching { JSONObject(MasqueNativeEngine.nativeGetStatusJson()) }.getOrNull()
                val phase = status?.optString("phase").orEmpty()
                if (phase == "connected") return@runCatching phase
                val err = status?.optString("errorMessage").orEmpty()
                if (phase == "error" || err.isNotBlank()) {
                    transportError = err.ifBlank { "ошибка MASQUE" }
                    break
                }
                Thread.sleep(250)
            }
            runCatching { MasqueNativeEngine.nativeStopSession() }
            lastError = transportError.ifBlank { "MASQUE не ответил вовремя" }
        }
        error(lastError.ifBlank { "MASQUE не запустился" })
    }

    fun stopMasque() {
        if (MasqueNativeEngine.isLoaded) runCatching { MasqueNativeEngine.nativeStopSession() }
    }

    fun masqueStatusJson(): String = if (MasqueNativeEngine.isLoaded) {
        runCatching { MasqueNativeEngine.nativeGetStatusJson() }.getOrDefault("")
    } else ""

    fun stop() {
        val proc = synchronized(lock) {
            val p = process
            process = null
            p
        }
        if (proc == null) return
        runCatching { proc.destroy() }
        if (!runCatching { proc.waitFor(700, TimeUnit.MILLISECONDS) }.getOrDefault(true)) {
            runCatching { proc.destroyForcibly() }
        }
    }
}
