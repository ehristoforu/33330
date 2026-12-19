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
    val starting: Boolean = false,
    val port: Int = 0,
    val message: String = "",
    val error: String = "",
    val link: String = "",
    val restarts: Int = 0,
    val updatedAtMs: Long = 0L,
)

object TgProxy {
    val available: Boolean get() = MirrlyEngine.available
    val unavailableReason: String get() = MirrlyEngine.loadError

    private val lock = Any()
    private val _status = MutableStateFlow(TgProxyStatus())
    val status: StateFlow<TgProxyStatus> = _status.asStateFlow()

    @Volatile var running: Boolean = false
        private set

    @Volatile var activePort: Int = 0
        private set

    private fun candidatePorts(preferred: Int): List<Int> =
        (listOf(preferred.coerceIn(1024, 65535)) + (1443..1453) + (1080..1090)).distinct()

    private fun portIsFree(port: Int): Boolean = runCatching {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("127.0.0.1", port), 1)
        }
        true
    }.getOrDefault(false)

    fun ensureSecret(settings: AppSettings, save: (String) -> Unit): String {
        val existing = settings.tgProxySecret.trim().lowercase()
        if (existing.length == 32 && existing.all { it in '0'..'9' || it in 'a'..'f' }) return existing
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it) }
        save(secret)
        return secret
    }

    fun start(context: Context, s: AppSettings, secret: String): Int = synchronized(lock) {
        startLocked(context.applicationContext ?: context, s, secret)
    }

    private fun startLocked(context: Context, s: AppSettings, secret: String): Int {
        if (!MirrlyEngine.available) {
            val msg = "движок недоступен: ${MirrlyEngine.loadError.ifBlank { "библиотека не загружена" }}"
            running = false
            activePort = 0
            _status.value = _status.value.copy(
                running = false,
                starting = false,
                port = 0,
                message = msg,
                error = msg,
                link = "",
                updatedAtMs = System.currentTimeMillis(),
            )
            return -3
        }
        if (running && activePort > 0 && probePort(activePort, 600)) {
            val link = buildLink(activePort, secret, s.tgProxyTls)
            _status.value = _status.value.copy(
                running = true,
                starting = false,
                port = activePort,
                message = "работает на 127.0.0.1:$activePort",
                error = "",
                link = link,
                updatedAtMs = System.currentTimeMillis(),
            )
            return 0
        }
        if (running || activePort > 0 || MirrlyEngine.isStarted) stopLocked()
        _status.value = _status.value.copy(
            running = false,
            starting = true,
            port = 0,
            message = "запуск…",
            error = "",
            link = "",
            updatedAtMs = System.currentTimeMillis(),
        )
        var chosen = 0
        var lastError = ""
        var lastCode = -1
        for (port in candidatePorts(s.tgProxyPort)) {
            if (!portIsFree(port)) continue
            val rc = runCatching { MirrlyEngine.start(context, port, secret, s) }.getOrElse { error ->
                lastError = error.message ?: error.javaClass.simpleName
                -4
            }
            lastCode = rc
            if (rc == 0) {
                chosen = port
                break
            }
            val nativeError = MirrlyEngine.lastStartError()
            if (nativeError.isNotBlank()) lastError = nativeError
            runCatching { MirrlyEngine.stop() }
            if (rc == -3) break
        }
        if (chosen > 0) {
            running = true
            activePort = chosen
            val link = buildLink(chosen, secret, s.tgProxyTls)
            _status.value = _status.value.copy(
                running = true,
                starting = false,
                port = chosen,
                message = "работает на 127.0.0.1:$chosen",
                error = "",
                link = link,
                updatedAtMs = System.currentTimeMillis(),
            )
            return 0
        }
        running = false
        activePort = 0
        val message = lastError.ifBlank { "не удалось запустить" }
        _status.value = _status.value.copy(
            running = false,
            starting = false,
            port = 0,
            message = message,
            error = message,
            link = "",
            updatedAtMs = System.currentTimeMillis(),
        )
        return if (lastCode != 0) lastCode else -1
    }

    fun restart(context: Context, s: AppSettings, secret: String): Int = synchronized(lock) {
        _status.value = _status.value.copy(
            restarts = _status.value.restarts + 1,
            updatedAtMs = System.currentTimeMillis(),
        )
        stopLocked()
        startLocked(context.applicationContext ?: context, s, secret)
    }

    fun stop(): Int = synchronized(lock) { stopLocked() }

    private fun stopLocked(): Int {
        val wasActive = running || activePort > 0 || MirrlyEngine.isStarted
        val rc = if (wasActive) runCatching { MirrlyEngine.stop() }.getOrDefault(-1) else 0
        running = false
        activePort = 0
        _status.value = _status.value.copy(
            running = false,
            starting = false,
            port = 0,
            message = "остановлен",
            error = "",
            link = "",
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

    private fun buildLink(port: Int, secret: String, tls: Boolean): String {
        val prefixed = MirrlyEngine.secretWithPrefix(secret, tls)
        return "tg://proxy?server=127.0.0.1&port=$port&secret=$prefixed"
    }

    fun link(port: Int, secret: String): String = link(port, secret, true)

    fun link(port: Int, secret: String, tls: Boolean): String =
        buildLink(if (activePort > 0) activePort else port, secret, tls)
}
