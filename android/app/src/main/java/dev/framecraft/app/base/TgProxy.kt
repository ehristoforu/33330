package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.data.AppSettings
import java.security.SecureRandom

object TgProxy {
    val available: Boolean get() = MirrlyEngine.available

    @Volatile var running: Boolean = false
        private set

    @Volatile var activePort: Int = 0
        private set

    private fun freePort(preferred: Int): Int {
        val candidates = listOf(preferred) + (1443..1453) + (1080..1090)
        for (port in candidates.distinct()) {
            if (port !in 1..65535) continue
            val ok = runCatching {
                java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress("127.0.0.1", port), 1) }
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

    fun start(context: Context, s: AppSettings, secret: String): Int {
        if (!MirrlyEngine.available) return -3
        val port = freePort(s.tgProxyPort)
        activePort = port
        val rc = runCatching { MirrlyEngine.start(context, port, secret, s) }.getOrDefault(-4)
        running = rc == 0
        return rc
    }

    fun stop(): Int {
        val rc = runCatching { MirrlyEngine.stop() }.getOrDefault(-1)
        running = false
        return rc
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
