package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

data class TgProxyStatus(
    val running: Boolean = false,
    val port: Int = 0,
    val message: String = "",
    val restarts: Int = 0,
    val updatedAtMs: Long = 0L,
)

object TgProxy {
    val available: Boolean get() = MirrlyEngine.available

    private val lock = Any()
    private val _status = MutableStateFlow(TgProxyStatus())
    val status: StateFlow<TgProxyStatus> = _status.asStateFlow()

    @Volatile var running: Boolean = false
        private set

    @Volatile var activePort: Int = 0
        private set

    private fun freePort(preferred: Int): Int {
        val candidates = listOf(preferred) + (1443..1453) + (1080..1090)
        for (port in candidates.distinct()) {
            if (port !in 1..65535) continue
            val ok = runCatching {
                ServerSocket().use { it.reuseAddress = true; it.bind(InetSocketAddress("127.0.0.1", port), 1) }
                true
            }.getOrDefault(false)
            if (ok) return port
        }
        return preferred
    }

    fun ensureSecret(settings: AppSettings, save: (String) -> Unit): String {
        if (settings.tgProxySecret.length == 32) return settings.tgProxySecret
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it) }
        save(secret)
        return secret
    }

    fun start(context: Context, s: AppSettings, secret: String): Int = synchronized(lock) {
        if (!MirrlyEngine.available) return -3
        if (running && activePort > 0 && probePort(activePort, 500)) return 0
        if (running || activePort > 0) stopLocked()
        val port = freePort(s.tgProxyPort)
        activePort = port
        val rc = runCatching { MirrlyEngine.start(context.applicationContext ?: context, port, secret, s) }
            .getOrDefault(-4)
        if (rc == 0) {
            running = true
            _status.value = TgProxyStatus(
                running = true,
                port = port,
                message = "запущен на 127.0.0.1:$port",
                restarts = _status.value.restarts,
                updatedAtMs = System.currentTimeMillis(),
            )
        } else {
            running = false
            activePort = 0
            val err = MirrlyEngine.lastStartError().ifBlank { "код $rc" }
            _status.value = _status.value.copy(
                running = false,
                port = 0,
                message = err,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        rc
    }

    fun stop(): Int = synchronized(lock) { stopLocked() }

    private fun stopLocked(): Int {
        val wasActive = running || activePort > 0
        val rc = if (wasActive) runCatching { MirrlyEngine.stop() }.getOrDefault(-1) else 0
        running = false
        activePort = 0
        _status.value = _status.value.copy(
            running = false,
            port = 0,
            message = "остановлен",
            updatedAtMs = System.currentTimeMillis(),
        )
        return rc
    }

    fun markRestart() {
        _status.value = _status.value.copy(
            restarts = _status.value.restarts + 1,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun probePort(port: Int = activePort, timeoutMs: Int = 1500): Boolean {
        if (port <= 0) return false
        val timeout = timeoutMs.coerceIn(100, 3000)
        return runCatching {
            Socket().use {
                it.connect(InetSocketAddress("127.0.0.1", port), timeout)
                true
            }
        }.getOrDefault(false)
    }

    fun isHealthy(timeoutMs: Int = 1000): Boolean {
        val port = activePort
        return running && port > 0 && probePort(port, timeoutMs)
    }

    fun stats(): String = MirrlyEngine.stats()

    fun onNetworkChanged() {
        if (running) MirrlyEngine.onNetworkChanged()
    }

    fun onScreenState(on: Boolean) {
        if (running) MirrlyEngine.onScreenState(on)
    }

    fun link(port: Int, secret: String): String =
        "tg://proxy?server=127.0.0.1&port=${if (activePort > 0) activePort else port}&secret=dd$secret"
}
