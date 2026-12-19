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
    fun GetSecretWithPrefix(): Pointer?
    fun FreeString(pointer: Pointer)
}

object MirrlyEngine {
    private val loaded: Pair<MirrlyLibrary?, String> by lazy {
        try {
            Native.load("mirrlyengine", MirrlyLibrary::class.java) to ""
        } catch (error: Throwable) {
            val msg = error.message.orEmpty().ifBlank { error.javaClass.simpleName }
            null to "${error.javaClass.simpleName}: $msg"
        }
    }

    val available: Boolean get() = loaded.first != null

    val loadError: String get() = loaded.second

    private val lib: MirrlyLibrary? get() = loaded.first

    private val profiles = listOf("chrome155", "chrome", "firefox", "safari", "randomized")

    @Volatile private var started = false
    @Volatile private var generation = 0L
    @Volatile private var screenOn = true

    val isStarted: Boolean get() = started

    private inline fun <T> safe(default: T, block: (MirrlyLibrary) -> T): T {
        val l = lib ?: return default
        return runCatching { block(l) }.getOrDefault(default)
    }

    private fun readString(block: (MirrlyLibrary) -> Pointer?): String? {
        val l = lib ?: return null
        val p = runCatching { block(l) }.getOrNull() ?: return null
        return try {
            p.getString(0L, "UTF-8")
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { l.FreeString(p) }
        }
    }

    private fun flag(value: Boolean): Int = if (value) 1 else 0

    fun start(context: Context, port: Int, secret: String, s: AppSettings): Int {
        val l = lib ?: return -3
        started = false
        safe(Unit) { it.SetCfProxyCacheDir(context.cacheDir.absolutePath) }
        safe(0) { it.SetPoolSize(8) }
        safe(0) { it.SetMtprotoStandbyPerActiveSlot(2) }
        safe(Unit) { it.SetTcpNoDelay(flag(s.tgProxyTcpNoDelay)) }
        safe(Unit) { it.SetTlsEnabled(flag(s.tgProxyTls)) }
        safe(Unit) { it.SetTlsClientHelloSplitEnabled(flag(s.tgProxySplit)) }
        safe(Unit) { it.SetTlsRecordPaddingEnabled(flag(s.tgProxyPadding)) }
        safe(Unit) { it.SetTlsSplitAllDomainsEnabled(flag(s.tgProxySplitAll)) }
        val wanted = s.tgProxyFingerprint.trim()
        val fingerprintList = if (wanted.isBlank() || wanted.equals("auto", true)) {
            profiles
        } else {
            (listOf(wanted) + profiles).distinct()
        }
        for (profile in fingerprintList) {
            if (safe(-1) { it.SetTlsFingerprintProfile(profile) } == 0) break
        }
        val domain = s.tgProxyCfDomain.trim().ifBlank {
            s.tgProxyWorkers.split(',', ';', ' ').firstOrNull { it.isNotBlank() }.orEmpty().trim()
        }
        safe(Unit) { it.SetCfProxyConfig(flag(s.tgProxyCf), domain) }
        safe(Unit) { it.SetWsHttpFallbackEnabled(flag(s.tgProxyPort80)) }
        safe(Unit) { it.SetFlowsealPerDcEnabled(flag(s.tgProxyFlowseal)) }
        safe(Unit) { it.SetMediaGatewayMode(s.tgProxyMediaGateway.coerceIn(0, 2)) }
        safe(Unit) { it.SetSocks5SafeMediaHandshakeEnabled(flag(s.tgProxySafeMedia)) }
        safe(Unit) { it.SetMediaCdnStripeEnabled(flag(s.tgProxyCdnStripe)) }
        safe(Unit) { it.SetDialThrottlingEnabled(flag(s.tgProxyPowerSave)) }
        val buf = s.tgProxyBufferKb.coerceIn(64, 2048) * 1024
        safe(0) { it.SetSocketBufferSizes(buf, buf) }
        safe(Unit) { it.SetScreenState(if (screenOn) 1 else 0, 0) }
        safe(Unit) { it.SetNetworkGeneration(generation) }
        safe(Unit) { it.SetSecret(secret) }
        val rc = runCatching { l.StartProxy("127.0.0.1", port, DC_IPS, secret, 0) }.getOrElse { -4 }
        if (rc == 0) {
            started = true
            safe(Unit) { it.WarmupWsPool() }
        }
        return rc
    }

    fun stop(): Int {
        started = false
        return safe(-1) { it.StopProxy() }
    }

    fun secretWithPrefix(secret: String, tls: Boolean): String {
        if (started) {
            val native = readString { it.GetSecretWithPrefix() }?.trim().orEmpty()
            if (native.isNotBlank()) return native
        }
        return if (tls) "ee$secret$DEFAULT_FAKE_TLS_DOMAIN_HEX" else "dd$secret"
    }

    fun lastStartError(): String {
        val raw = readString { it.GetLastStartError() }.orEmpty().trim()
        return raw
    }

    fun stats(): String {
        val raw = readString { it.GetStats() }.orEmpty().trim()
        if (raw.startsWith("{") && raw != "{}") return raw
        val json = readString { it.GetStatsJson() }.orEmpty().trim()
        if (json.startsWith("{") && json != "{}") return json
        return raw.ifBlank { json }
    }

    fun onNetworkChanged() {
        generation += 1
        val gen = generation
        safe(Unit) { it.ResetNetworkSockets() }
        safe(Unit) { it.SetNetworkGeneration(gen) }
    }

    fun onScreenState(on: Boolean) {
        screenOn = on
        safe(Unit) { it.SetScreenState(if (on) 1 else 0, 0) }
        if (on) safe(Unit) { it.OnScreenWakeup() }
    }

    const val DEFAULT_FAKE_TLS_DOMAIN_HEX = "7777772e676f6f676c652e636f6d"

    const val DC_IPS =
        "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91,5:91.108.56.130"
}
