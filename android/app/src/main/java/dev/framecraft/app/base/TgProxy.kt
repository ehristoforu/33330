package dev.framecraft.app.base

import android.content.Context
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.framecraft.app.data.AppSettings
import java.security.SecureRandom

interface TgProxyLibrary : Library {
    fun StartProxy(host: String, port: Int, dcIps: String, secret: String, verbose: Int): Int
    fun StopProxy(): Int
    fun SetPoolSize(size: Int)
    fun SetBufferSizeKb(kb: Int)
    fun SetCfProxyCacheDir(dir: String)
    fun SetCfProxyConfig(enabled: Int, priority: Int, userDomain: String)
    fun SetCfWorkerDomains(domains: String)
    fun SetFakeTlsDomain(domain: String)
    fun SetDisableSecure(value: Int)
    fun SetForceTestDc(value: Int)
    fun SetProxyProtocol(value: Int)
    fun SetSecret(secret: String)
    fun GetStats(): Pointer?
    fun GetSecretWithPrefix(): Pointer?
    fun FreeString(pointer: Pointer)
}

object TgProxy {
    private const val DEFAULT_DC_IPS =
        "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91"

    val available: Boolean = MirrlyEngine.available || try {
        Native.load("tgwsproxy", TgProxyLibrary::class.java)
        true
    } catch (_: Throwable) {
        false
    }

    @Volatile private var usingMirrly = false

    @Volatile var running: Boolean = false
        private set

    private val lib: TgProxyLibrary? by lazy {
        runCatching { Native.load("tgwsproxy", TgProxyLibrary::class.java) }.getOrNull()
    }

    fun ensureSecret(settings: AppSettings, save: (String) -> Unit): String {
        if (settings.tgProxySecret.length == 32) return settings.tgProxySecret
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it) }
        save(secret)
        return secret
    }

    fun start(context: Context, s: AppSettings, secret: String): Int {
        if (MirrlyEngine.available) {
            usingMirrly = true
            val domain = s.tgProxyCfDomain.trim().ifBlank {
                s.tgProxyWorkers.split(',', ';', ' ').firstOrNull { it.isNotBlank() }.orEmpty().trim()
            }
            val rc = MirrlyEngine.start(context, s.tgProxyPort, secret, s.tgProxyCf, domain, s.tgProxyPort80, 8)
            running = rc == 0
            return rc
        }
        usingMirrly = false
        val lib = lib ?: return -3
        lib.SetCfProxyCacheDir(context.cacheDir.absolutePath)
        lib.SetPoolSize(8)
        lib.SetBufferSizeKb(1024)
        lib.SetSecret(secret)
        lib.SetCfProxyConfig(if (s.tgProxyCf) 1 else 0, 1, s.tgProxyCfDomain.trim())
        lib.SetCfWorkerDomains(s.tgProxyWorkers.trim())
        lib.SetDisableSecure(if (s.tgProxyPort80) 1 else 0)
        lib.SetForceTestDc(0)
        lib.SetProxyProtocol(0)
        val rc = lib.StartProxy("127.0.0.1", s.tgProxyPort, DEFAULT_DC_IPS, secret, 0)
        running = rc == 0
        return rc
    }

    fun stop(): Int {
        val rc = if (usingMirrly) MirrlyEngine.stop() else lib?.StopProxy() ?: -1
        running = false
        return rc
    }

    fun stats(): String {
        if (usingMirrly) return MirrlyEngine.stats()
        val lib = lib ?: return ""
        val p = lib.GetStats() ?: return ""
        return try {
            p.getString(0L, "UTF-8")
        } finally {
            lib.FreeString(p)
        }
    }

    fun link(port: Int, secret: String): String =
        "tg://proxy?server=127.0.0.1&port=$port&secret=dd$secret"
}
