package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.ParcelFileDescriptor
import dev.framecraft.app.tunnel.CoreController
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object LanternEngine {
    const val SOCKS_PORT = LanternCatalog.PROXY_PORT
    private const val TAG = "lantern"
    private const val CONNECT_TIMEOUT_SECONDS = 180L
    private const val CONTROL_READY_TIMEOUT_MS = 10_000L

    private val running = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private val generationLock = Any()
    private val startLock = Any()

    @Volatile private var stopRequested = false
    @Volatile private var lastError = ""
    @Volatile private var tunnelAttemptActive = false
    @Volatile private var startedConfigKey = ""
    @Volatile var warpSocksPort: Int = 0
    @Volatile var onHealthVerdict: ((String) -> Unit)? = null

    init {
        LanternHealth.onVerdict = { reason ->
            val callback = onHealthVerdict
            if (callback != null) callback(reason)
            LanternHealth.handled()
        }
    }

    private fun root(context: Context): File =
        File(context.applicationContext.filesDir, "lantern-radiance")

    private fun dataDir(context: Context): File = File(root(context), "data")

    fun binary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "liblantern.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun isSessionActive(): Boolean = running.get() && LanternProcess.isAlive()

    internal fun isBusy(): Boolean = tunnelAttemptActive || running.get()

    val isRunning: Boolean
        get() {
            if (!running.get() || !LanternProcess.isAlive()) return false
            return runCatching {
                LanternControl.request("GET", "/status", timeoutMs = 350).optString("status")
                    .equals("connected", ignoreCase = true)
            }.getOrDefault(false)
        }

    fun errorMessage(): String = lastError.ifBlank { UiText.get(R.string.ui_dvizhok_lantern_ne_zapustilsya) }

    fun armForStart(): Long = synchronized(generationLock) {
        stopRequested = false
        running.set(false)
        lastError = ""
        tunnelAttemptActive = true
        LanternIdleReaper.touch()
        generation.incrementAndGet()
    }

    fun attemptFinished(attempt: Long) {
        synchronized(generationLock) {
            val gen = generation.get()
            if (gen == attempt || (gen == attempt + 1L && stopRequested)) {
                tunnelAttemptActive = false
            }
        }
    }

    fun isCurrent(attempt: Long): Boolean = generation.get() == attempt && !stopRequested

    fun isStoppingAttempt(attempt: Long): Boolean = generation.get() == attempt + 1L && stopRequested

    fun ensureSidecar(context: Context): Boolean {
        val app = context.applicationContext ?: context
        restartForConfigIfIdle(app)
        if (LanternControl.alive(800)) return true
        if (waitExistingSidecar()) return true
        if (isBusy()) return false
        if (LanternProcess.isAlive()) return false
        val attempt = armForStart()
        val ready = try {
            startProcess(context, attempt) && awaitControlReady(attempt)
        } finally {
            attemptFinished(attempt)
        }
        if (ready) LanternIdleReaper.ensure()
        return ready
    }

    fun ensureSidecarForConnect(context: Context, attempt: Long): Boolean {
        val app = context.applicationContext ?: context
        restartForConfig(app, isCurrent(attempt))
        if (LanternControl.alive(800)) return true
        if (waitExistingSidecar()) return true
        if (LanternProcess.isAlive()) return false
        return startProcess(context, attempt) && awaitControlReady(attempt)
    }

    private fun restartForConfigIfIdle(context: Context) {
        restartForConfig(context, allowWhileBusy = false)
    }

    private fun restartForConfig(context: Context, allowWhileBusy: Boolean) {
        if (!allowWhileBusy && isBusy()) return
        if (!LanternProcess.isAlive() || startedConfigKey == configKey(context)) return
        LanternProcess.stop()
        LanternProcess.awaitPreviousStop()
        startedConfigKey = ""
    }

    private fun configKey(context: Context): String {
        val settings = LanternDefaults.settings(context)
        val pool = LanternCatalog.normalizePoolTag(settings.lanternPool)
        val locale = LanternDefaults.resolveLocale(context, settings)
        return "$pool|$locale|$warpSocksPort"
    }

    fun resetIdleSidecar() {
        if (isBusy() || !LanternProcess.isAlive()) return
        LanternProcess.stop()
        LanternProcess.awaitPreviousStop()
        LanternControl.token = ""
        LanternControl.socketPath = ""
        startedConfigKey = ""
        LanternTunHandoff.close()
    }

    private fun waitExistingSidecar(): Boolean {
        if (!LanternProcess.isAlive()) return false
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            if (LanternControl.alive(1500)) return true
            if (!LanternProcess.isAlive()) return false
            Thread.sleep(200L)
        }
        return LanternControl.alive(1500)
    }

    fun startTunHandoffService(context: Context, establishTun: (LanternTunRequest) -> ParcelFileDescriptor): Boolean =
        LanternTunHandoff.start(context, establishTun)

    fun connect(context: Context, attempt: Long): Boolean {
        tunnelAttemptActive = true
        LanternIdleReaper.touch()
        return connectInner(context, attempt)
    }

    private fun connectInner(context: Context, attempt: Long): Boolean {
        return try {
            if (!isCurrent(attempt)) return false
            if (!startProcess(context, attempt)) return false
            if (!isCurrent(attempt)) return false
            CoreController.log("[$TAG] waiting for public server configuration")
            val response = LanternProcess.connectRequest(CONNECT_TIMEOUT_SECONDS)
            if (!response.optBoolean("ok")) {
                error(response.optString("error").ifBlank { "Lantern could not connect to a public server" })
            }
            if (!isCurrent(attempt)) return false
            running.set(true)
            val deadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < deadline) {
                if (!isCurrent(attempt)) return false
                if (isRunning && isSocksReady()) {
                    CoreController.log("[$TAG] connected to public server; local proxy ready")
                    return true
                }
                Thread.sleep(150L)
            }
            error("engine reported connected but its local proxy did not open")
        } catch (t: Throwable) {
            if (isCurrent(attempt)) {
                lastError = t.message ?: t.javaClass.simpleName
                CoreController.log("[$TAG] connect failed: $lastError")
            }
            false
        }
    }

    fun isSocksReady(): Boolean = try {
        Socket().use { socket -> socket.connect(InetSocketAddress("127.0.0.1", SOCKS_PORT), 350) }
        true
    } catch (_: Throwable) {
        false
    }

    private fun startProcess(context: Context, attempt: Long): Boolean = synchronized(startLock) {
        LanternProcess.awaitPreviousStop()
        if (!isCurrent(attempt)) return@synchronized false
        if (LanternProcess.isAlive()) return@synchronized true
        val app = context.applicationContext ?: context
        val bin = binary(app)
        if (!bin.isFile) {
            lastError = "sidecar binary is missing at ${bin.absolutePath}"
            CoreController.log("[$TAG] $lastError")
            return@synchronized false
        }
        val root = root(app)
        val data = File(root, "data")
        val logs = File(root, "logs")
        if (!(data.mkdirs() || data.isDirectory) || !(logs.mkdirs() || logs.isDirectory)) {
            lastError = "could not create Lantern data directories"
            return@synchronized false
        }
        val token = LanternDefaults.newControlToken()
        val settings = LanternDefaults.settings(app)
        val locale = LanternDefaults.resolveLocale(app, settings)
        val pool = LanternCatalog.normalizePoolTag(settings.lanternPool)
        LanternControl.token = token
        LanternControl.socketPath = ""
        val started = try {
            LanternProcess.start(
                context = app,
                bin = bin,
                root = root,
                data = data,
                logs = logs,
                socksPort = SOCKS_PORT,
                token = token,
                pool = pool,
                locale = locale,
                warpSocksPort = warpSocksPort,
                onPort = { port -> LanternControl.socketPath = "127.0.0.1:$port" },
                onLine = { line, lower -> handleLogLine(line, lower) },
            )
        } catch (t: Throwable) {
            lastError = "could not start Lantern sidecar: ${t.message}"
            CoreController.log("[$TAG] $lastError")
            return@synchronized false
        }
        if (!isCurrent(attempt)) {
            started.destroy()
            runCatching { if (!started.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) started.destroyForcibly() }
            return@synchronized false
        }
        startedConfigKey = "$pool|$locale|$warpSocksPort"
        running.set(false)
        LanternIdleReaper.touch()
        CoreController.log("[$TAG] sidecar started · pool=$pool · DNS $locale")
        val ready = awaitControlReady(attempt)
        if (!ready && isCurrent(attempt)) {
            if (!LanternProcess.isAlive()) {
                lastError = "Lantern sidecar exited before ready"
                CoreController.log("[$TAG] $lastError")
            }
            LanternProcess.stop()
            LanternControl.token = ""
            LanternControl.socketPath = ""
            startedConfigKey = ""
            runCatching { LanternProcess.awaitPreviousStop() }
        }
        ready
    }

    private fun handleLogLine(line: String, lower: String) {
        LanternHealth.feed(lower, isSessionActive())
        val noisy = lower.contains("error") || lower.contains("warn") ||
            lower.contains("connected") || lower.contains("tun") ||
            lower.contains("dns") || lower.contains("rule-set") ||
            lower.contains("lookup") || lower.contains("fakeip")
        if (noisy && LanternLogGate.shouldEmit(lower)) {
            if (lower.contains("error")) lastError = line.take(500)
            CoreController.log("[$TAG] ${line.take(400)}")
        }
    }

    private fun awaitControlReady(attempt: Long): Boolean {
        val deadline = System.currentTimeMillis() + CONTROL_READY_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!isCurrent(attempt)) return false
            if (!LanternProcess.isAlive()) {
                lastError = "Lantern sidecar exited before control API became ready"
                return false
            }
            if (LanternControl.available() && LanternProcess.controlAlive(1500)) return true
            Thread.sleep(120L)
        }
        lastError = "Lantern control API did not become ready"
        return false
    }

    fun cancelConnect(attempt: Long): Boolean = synchronized(generationLock) {
        if (generation.get() != attempt || stopRequested) return@synchronized false
        generation.incrementAndGet()
        stopRequested = true
        running.set(false)
        if (LanternProcess.isAlive()) runCatching { LanternControl.request("POST", "/cancel", timeoutMs = 300) }
        true
    }

    fun shutdown() {
        stopRequested = true
        generation.incrementAndGet()
        running.set(false)
        tunnelAttemptActive = false
        if (LanternProcess.isAlive()) {
            runCatching { LanternControl.request("POST", "/cancel", timeoutMs = 300) }
            runCatching { LanternControl.request("POST", "/disconnect", timeoutMs = 1200) }
        }
        LanternTunHandoff.close()
        LanternControl.token = ""
        LanternControl.socketPath = ""
        startedConfigKey = ""
        LanternProcess.stop()
        LanternHealth.reset()
        onHealthVerdict = null
        warpSocksPort = 0
    }

    fun stopTunnelKeepProcess() {
        running.set(false)
        if (LanternProcess.isAlive()) {
            runCatching { LanternControl.request("POST", "/disconnect", timeoutMs = 1200) }
        }
        LanternTunHandoff.close()
    }

}
