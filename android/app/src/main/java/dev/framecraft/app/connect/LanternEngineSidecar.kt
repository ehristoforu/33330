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

internal fun lanternConfigKey(context: Context): String {
    val settings = LanternDefaults.settings(context)
    val pool = LanternCatalog.normalizePoolTag(settings.lanternPool)
    val locale = LanternDefaults.resolveLocale(context, settings)
    return "$pool|$locale|${LanternEngine.warpSocksPort}"
}

internal fun lanternWaitExistingSidecar(): Boolean {
    if (!LanternProcess.isAlive()) return false
    val deadline = System.currentTimeMillis() + 15_000L
    while (System.currentTimeMillis() < deadline) {
        if (LanternControl.alive(1500)) return true
        if (!LanternProcess.isAlive()) return false
        Thread.sleep(200L)
    }
    return LanternControl.alive(1500)
}

internal fun lanternHandleLogLine(line: String, lower: String) {
    LanternHealth.feed(lower, LanternEngine.isSessionActive())
    val noisy = lower.contains("error") || lower.contains("warn") ||
        lower.contains("connected") || lower.contains("tun") ||
        lower.contains("dns") || lower.contains("rule-set") ||
        lower.contains("lookup") || lower.contains("fakeip")
    if (noisy && LanternLogGate.shouldEmit(lower)) {
        if (lower.contains("error")) LanternEngine.lastError = line.take(500)
        CoreController.log("[${LanternEngine.TAG}] ${line.take(400)}")
    }
}

internal fun lanternAwaitControlReady(attempt: Long): Boolean {
    val deadline = System.currentTimeMillis() + LanternEngine.CONTROL_READY_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
        if (!LanternEngine.isCurrent(attempt)) return false
        if (!LanternProcess.isAlive()) {
            LanternEngine.lastError = "Lantern sidecar exited before control API became ready"
            return false
        }
        if (LanternControl.available() && LanternProcess.controlAlive(1500)) return true
        Thread.sleep(120L)
    }
    LanternEngine.lastError = "Lantern control API did not become ready"
    return false
}

internal fun lanternStartProcess(context: Context, attempt: Long): Boolean = synchronized(LanternEngine.startLock) {
    LanternProcess.awaitPreviousStop()
    if (!LanternEngine.isCurrent(attempt)) return@synchronized false
    if (LanternProcess.isAlive()) return@synchronized true
    val app = context.applicationContext ?: context
    val bin = LanternEngine.binary(app)
    if (!bin.isFile) {
        LanternEngine.lastError = "sidecar binary is missing at ${bin.absolutePath}"
        CoreController.log("[${LanternEngine.TAG}] ${LanternEngine.lastError}")
        return@synchronized false
    }
    val root = LanternEngine.root(app)
    val data = File(root, "data")
    val logs = File(root, "logs")
    if (!(data.mkdirs() || data.isDirectory) || !(logs.mkdirs() || logs.isDirectory)) {
        LanternEngine.lastError = "could not create Lantern data directories"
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
            socksPort = LanternEngine.SOCKS_PORT,
            token = token,
            pool = pool,
            locale = locale,
            warpSocksPort = LanternEngine.warpSocksPort,
            onPort = { port -> LanternControl.socketPath = "127.0.0.1:$port" },
            onLine = { line, lower -> lanternHandleLogLine(line, lower) },
        )
    } catch (t: Throwable) {
        LanternEngine.lastError = "could not start Lantern sidecar: ${t.message}"
        CoreController.log("[${LanternEngine.TAG}] ${LanternEngine.lastError}")
        return@synchronized false
    }
    if (!LanternEngine.isCurrent(attempt)) {
        started.destroy()
        runCatching { if (!started.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) started.destroyForcibly() }
        return@synchronized false
    }
    LanternEngine.startedConfigKey = "$pool|$locale|${LanternEngine.warpSocksPort}"
    LanternEngine.running.set(false)
    LanternIdleReaper.touch()
    CoreController.log("[${LanternEngine.TAG}] sidecar started · pool=$pool · DNS $locale")
    val ready = lanternAwaitControlReady(attempt)
    if (!ready && LanternEngine.isCurrent(attempt)) {
        if (!LanternProcess.isAlive()) {
            LanternEngine.lastError = "Lantern sidecar exited before ready"
            CoreController.log("[${LanternEngine.TAG}] ${LanternEngine.lastError}")
        }
        LanternProcess.stop()
        LanternControl.token = ""
        LanternControl.socketPath = ""
        LanternEngine.startedConfigKey = ""
        runCatching { LanternProcess.awaitPreviousStop() }
    }
    ready
}
