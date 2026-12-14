package dev.framecraft.app.base

import android.content.Context
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.framecraft.app.data.AppSettings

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
    fun SetFlowsealPerDcEnabled(enabled: Int)
    fun SetMediaGatewayMode(mode: Int)
    fun SetSocks5SafeMediaHandshakeEnabled(enabled: Int)
    fun SetMediaCdnStripeEnabled(enabled: Int)
    fun SetTcpNoDelay(enabled: Int)
    fun SetDialThrottlingEnabled(enabled: Int)
    fun SetMtprotoStandbyPerActiveSlot(size: Int): Int
    fun SetSocketBufferSizes(recvSize: Int, sendSize: Int): Int
    fun SetNetworkGeneration(gen: Long)
    fun SetScreenState(screenOn: Int, powerSaveMode: Int)
    fun ResetNetworkSockets()
    fun SuspendNetworkSockets()
    fun OnScreenWakeup()
    fun WarmupWsPool()
    fun GetStats(): Pointer?
    fun GetStatsJson(): Pointer?
    fun GetLastStartError(): Pointer?
    fun FreeString(pointer: Pointer)
}

object MirrlyEngine {
    val available: Boolean = runCatching {
        Native.load("mirrlyengine", MirrlyLibrary::class.java)
        true
    }.getOrDefault(false)

    private val lib: MirrlyLibrary? by lazy {
        runCatching { Native.load("mirrlyengine", MirrlyLibrary::class.java) }.getOrNull()
    }

    private val profiles = listOf("chrome155", "chrome", "firefox", "safari")

    @Volatile private var generation = 0L
    @Volatile private var screenOn = true

    private inline fun <T> safe(default: T, block: (MirrlyLibrary) -> T): T {
        val l = lib ?: return default
        return runCatching { block(l) }.getOrDefault(default)
    }

    fun start(context: Context, port: Int, secret: String, s: AppSettings): Int {
        val l = lib ?: return -3
        l.SetCfProxyCacheDir(context.cacheDir.absolutePath)
        l.SetPoolSize(8)
        l.SetTlsEnabled(if (s.tgProxyTls) 1 else 0)
        l.SetTlsClientHelloSplitEnabled(if (s.tgProxySplit) 1 else 0)
        l.SetTlsRecordPaddingEnabled(if (s.tgProxyPadding) 1 else 0)
        l.SetTlsSplitAllDomainsEnabled(if (s.tgProxySplitAll) 1 else 0)
        val wanted = s.tgProxyFingerprint.trim()
        val list = if (wanted.isBlank() || wanted.equals("auto", true)) profiles else listOf(wanted)
        for (profile in list) {
            if (runCatching { l.SetTlsFingerprintProfile(profile) }.getOrDefault(0) == 0) break
        }
        val domain = s.tgProxyCfDomain.trim().ifBlank {
            s.tgProxyWorkers.split(',', ';', ' ').firstOrNull { it.isNotBlank() }.orEmpty().trim()
        }
        l.SetCfProxyConfig(if (s.tgProxyCf) 1 else 0, domain)
        l.SetWsHttpFallbackEnabled(if (s.tgProxyPort80) 1 else 0)
        safe(0) { it.SetFlowsealPerDcEnabled(if (s.tgProxyFlowseal) 1 else 0) }
        safe(0) { it.SetTcpNoDelay(if (s.tgProxyTcpNoDelay) 1 else 0) }
        safe(0) { it.SetMediaGatewayMode(s.tgProxyMediaGateway.coerceIn(0, 2)) }
        safe(0) { it.SetSocks5SafeMediaHandshakeEnabled(if (s.tgProxySafeMedia) 1 else 0) }
        safe(0) { it.SetMediaCdnStripeEnabled(if (s.tgProxyCdnStripe) 1 else 0) }
        safe(0) { it.SetDialThrottlingEnabled(if (s.tgProxyPowerSave) 1 else 0) }
        safe(0) { it.SetMtprotoStandbyPerActiveSlot(2) }
        val buf = s.tgProxyBufferKb.coerceIn(64, 2048) * 1024
        safe(0) { it.SetSocketBufferSizes(buf, buf) }
        safe(0) { it.SetScreenState(if (screenOn) 1 else 0, 0) }
        safe(0) { it.SetNetworkGeneration(generation) }
        l.SetSecret(secret)
        val rc = l.StartProxy("127.0.0.1", port, DC_IPS, secret, 0)
        if (rc == 0) safe(0) { it.WarmupWsPool() }
        return rc
    }

    fun stop(): Int = safe(-1) { it.StopProxy() }

    fun onNetworkChanged() {
        generation += 1
        val gen = generation
        safe(0) { it.ResetNetworkSockets() }
        safe(0) { it.SetNetworkGeneration(gen) }
    }

    fun onScreenState(on: Boolean) {
        screenOn = on
        safe(0) { it.SetScreenState(if (on) 1 else 0, 0) }
        if (on) safe(0) { it.OnScreenWakeup() }
    }

    fun lastStartError(): String {
        val l = lib ?: return ""
        val p = runCatching { l.GetLastStartError() }.getOrNull() ?: return ""
        return try {
            p.getString(0L, "UTF-8")
        } finally {
            runCatching { l.FreeString(p) }
        }
    }

    fun stats(): String {
        val l = lib ?: return ""
        val p = runCatching { l.GetStats() }.getOrNull() ?: return ""
        return try {
            p.getString(0L, "UTF-8")
        } finally {
            runCatching { l.FreeString(p) }
        }
    }

    const val DC_IPS =
        "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91,5:91.108.56.130,203:91.105.192.100"
}
