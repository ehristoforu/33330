package dev.framecraft.app.base

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

interface MirrlyLibrary : Library {
    fun StartProxy(host: String, port: Int, dcIps: String, secret: String, verbose: Int): Int
    fun StopProxy(): Int
    fun SetPoolSize(size: Int): Int
    fun SetCfProxyCacheDir(dir: String)
    fun SetCfProxyConfig(enabled: Int, userDomain: String)
    fun SetTlsEnabled(enabled: Int)
    fun SetTlsClientHelloSplitEnabled(enabled: Int)
    fun SetTlsRecordPaddingEnabled(enabled: Int)
    fun SetTlsSplitAllDomainsEnabled(enabled: Int)
    fun SetTlsFingerprintProfile(profile: String): Int
    fun SetWsHttpFallbackEnabled(enabled: Int)
    fun SetSecret(secret: String): Int
    fun GetStats(): Pointer?
    fun FreeString(pointer: Pointer)
}

object MirrlyEngine {
    val available: Boolean = try {
        Native.load("mirrlyengine", MirrlyLibrary::class.java)
        true
    } catch (_: Throwable) {
        false
    }

    private val lib: MirrlyLibrary? by lazy {
        runCatching { Native.load("mirrlyengine", MirrlyLibrary::class.java) }.getOrNull()
    }

    private val profiles = listOf("chrome155", "chrome", "firefox", "safari")

    fun start(context: android.content.Context, port: Int, secret: String, cf: Boolean, cfDomain: String, http80: Boolean, pool: Int): Int {
        val lib = lib ?: return -3
        lib.SetCfProxyCacheDir(context.cacheDir.absolutePath)
        lib.SetPoolSize(pool)
        lib.SetTlsEnabled(1)
        lib.SetTlsClientHelloSplitEnabled(1)
        lib.SetTlsRecordPaddingEnabled(1)
        lib.SetTlsSplitAllDomainsEnabled(1)
        for (profile in profiles) {
            if (lib.SetTlsFingerprintProfile(profile) == 0) break
        }
        lib.SetCfProxyConfig(if (cf) 1 else 0, cfDomain)
        lib.SetWsHttpFallbackEnabled(if (http80) 1 else 0)
        lib.SetSecret(secret)
        return lib.StartProxy("127.0.0.1", port, DC_IPS, secret, 0)
    }

    fun stop(): Int = lib?.StopProxy() ?: -1

    fun stats(): String {
        val lib = lib ?: return ""
        val p = lib.GetStats() ?: return ""
        return try {
            p.getString(0L, "UTF-8")
        } finally {
            lib.FreeString(p)
        }
    }

    const val DC_IPS = "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91"
}
