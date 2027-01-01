package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.content.Intent
import android.content.IntentFilter
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import org.json.JSONObject
import java.io.File

object MirrlyEngine {
    const val START_OK = 0
    const val START_ERR_ADDR_IN_USE = -3
    const val START_ERR_PERMISSION_DENIED = -4
    const val START_ERR_OTHER = -5

    const val LIFECYCLE_SCREEN_STATE = 1
    const val LIFECYCLE_SCREEN_WAKEUP = 2
    const val LIFECYCLE_NETWORK_HANDOVER = 3
    const val LIFECYCLE_NETWORK_OFFLINE = 4

    const val DC_IPS =
        "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91,5:91.108.56.130,203:91.105.192.100"
    const val DEFAULT_FAKE_TLS_DOMAIN_HEX = "7777772e676f6f676c652e636f6d"

    private val profiles = listOf("chrome", "firefox", "safari", "ios", "randomized")

    @Volatile var verboseLogs: Boolean = false
    @Volatile private var protectHandler: ((Int) -> Boolean)? = null

    private val protectCallback = object : ProtectSocketCallback {
        override fun invoke(fd: Int): Int {
            val handler = protectHandler
            return if (handler == null) 1 else if (runCatching { handler(fd) }.getOrDefault(false)) 1 else 0
        }
    }

    private val logCallback = object : EngineLogCallback {
        override fun invoke(level: Int, message: Pointer?, userData: Pointer?) {
            if (!verboseLogs || message == null) return
            val text = runCatching { message.getString(0L, "UTF-8") }.getOrNull()
            if (!text.isNullOrBlank()) CoreController.log("[tg] native[$level]: ${text.take(300)}")
        }
    }

    private val loaded: Pair<MirrlyLibrary?, String> by lazy {
        try {
            val library = Native.load("mirrlyengine", MirrlyLibrary::class.java)
            runCatching { library.SetAutoPilotEnabled(0) }
            runCatching { library.SetLogCallback(logCallback, null) }
            runCatching { library.SetProtectSocketCallback(protectCallback) }
            library to ""
        } catch (error: Throwable) {
            val msg = error.message.orEmpty().ifBlank { error.javaClass.simpleName }
            null to "${error.javaClass.simpleName}: $msg"
        }
    }

    val available: Boolean get() = loaded.first != null
    val loadError: String get() = loaded.second
    internal val lib: MirrlyLibrary? get() = loaded.first

    fun resolveDohMode(s: AppSettings): String = MirrlyConfig.resolveDohMode(s)
    fun resolveBatteryQos(mode: String, activeScreen: Boolean, saving: Boolean): Int =
        MirrlyConfig.resolveBatteryQos(mode, activeScreen, saving)
    fun resolveZombieAge(s: AppSettings, isMobile: Boolean): Int = MirrlyConfig.resolveZombieAge(s, isMobile)
    fun resolveKeepAlive(s: AppSettings, isMobile: Boolean): Int = MirrlyConfig.resolveKeepAlive(s, isMobile)
    fun resolveIpFamily(s: AppSettings): String = MirrlyConfig.resolveIpFamily(s)
    fun buildNetworkProfileJson(net: EngineNetwork, s: AppSettings): String =
        MirrlyConfig.buildNetworkProfileJson(net, s)

    @Volatile private var started = false
    @Volatile private var generation = 0L
    @Volatile private var screenOn = true
    @Volatile private var powerSave = false

    val isStarted: Boolean get() = started
    val currentGeneration: Long get() = generation

    fun attachVpnProtector(handler: ((Int) -> Boolean)?) {
        protectHandler = handler
    }

    internal fun readString(block: (MirrlyLibrary) -> Pointer?): String {
        val library = lib ?: return ""
        val pointer = runCatching { block(library) }.getOrNull() ?: return ""
        return try {
            pointer.getString(0L, "UTF-8").orEmpty().trim()
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { library.FreeString(pointer) }
        }
    }

    fun configure(context: Context, s: AppSettings, net: EngineNetwork): Int {
        val library = lib ?: return START_ERR_OTHER
        generation = net.generation
        screenOn = net.screenOn
        powerSave = net.powerSave
        verboseLogs = s.tgProxyVerbose
        val cacheDir = File(context.cacheDir, "mirrly_cf").apply { mkdirs() }
        val domain = MirrlyConfig.cfDomainFor(s)
        val bufferBytes = (s.tgProxyBufferKb.coerceIn(32, 2048) * 1024)
        val http80 = s.tgProxyHttp80
        val tlsEnabled = !http80 && s.tgProxyTls
        return try {
            runCatching { library.SetAutoPilotEnabled(0) }
            library.SetCfProxyCacheDir(cacheDir.absolutePath)
            library.SetDohMode(MirrlyConfig.resolveDohMode(s))
            MirrlyConfig.applyNetworkProfile(library, net, s)
            library.SetIpv6OnlyNetwork(flag(net.ipv6Only))
            library.SetNetworkGeneration(net.generation)
            library.SetZombiePoolMaxAgeSecs(MirrlyConfig.resolveZombieAge(s, net.isMobile))
            library.SetTcpMss(s.tgProxyTcpMss)
            library.SetPoolSize(s.tgProxyPoolSize.coerceIn(1, 16))
            library.SetMtprotoStandbyPerActiveSlot(s.tgProxyStandby.coerceIn(1, 4))
            library.SetSocketBufferSizes(bufferBytes, bufferBytes)
            library.SetTcpNoDelay(flag(s.tgProxyTcpNoDelay))
            library.SetSocks5Auth(s.tgProxySocksUser, s.tgProxySocksPass)
            library.SetTlsEnabled(flag(tlsEnabled))
            library.SetWsHttpFallbackEnabled(flag(tlsEnabled))
            library.SetTlsRecordPaddingEnabled(flag(s.tgProxyPadding))
            library.SetTlsClientHelloSplitEnabled(flag(s.tgProxySplit))
            library.SetTlsSplitAllDomainsEnabled(flag(s.tgProxySplitAll))
            library.SetTlsSplitOptions(
                MirrlyConfig.splitMode(s),
                if (s.tgProxySplit) s.tgProxySplitDelayMs.coerceIn(0, 50) else 0,
                flag(s.tgProxyRecordFragment && s.tgProxySplit),
            )
            applyFingerprint(library, s.tgProxyFingerprint)
            library.SetCfProxyConfig(flag(s.tgProxyCf), if (s.tgProxyCf) domain else "")
            library.SetFlowsealPerDcEnabled(flag(s.tgProxyFlowseal))
            library.SetMediaGatewayMode(s.tgProxyMediaGateway.coerceIn(0, 2))
            library.SetSocks5SafeMediaHandshakeEnabled(flag(s.tgProxySafeMedia))
            library.SetMediaCdnStripeEnabled(flag(s.tgProxyCdnStripe))
            library.SetSocks5Optimistic(flag(s.tgProxySocksOptimistic))
            library.SetSocks5UplinkMode(MirrlyConfig.resolveUplinkMode(s))
            library.SetDialThrottlingEnabled(flag(s.tgProxyPowerSave))
            library.SetScreenState(flag(net.screenOn), flag(net.powerSave))
            library.SetBatteryQoSLevel(MirrlyConfig.resolveBatteryQos(s.tgProxyBatteryQos, net.screenOn, net.powerSave))
            START_OK
        } catch (error: Throwable) {
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_oshibka_nastroyki_dvizhka, error.message ?: error.javaClass.simpleName))
            START_ERR_OTHER
        }
    }

    private fun applyFingerprint(library: MirrlyLibrary, wanted: String) {
        val clean = wanted.trim()
        val list = if (clean.isBlank() || clean.equals("auto", true)) {
            profiles
        } else {
            (listOf(clean) + profiles).distinct()
        }
        for (profile in list) {
            if (runCatching { library.SetTlsFingerprintProfile(profile) }.getOrDefault(-1) == 0) break
        }
    }

    fun start(context: Context, s: AppSettings, secret: String, host: String, port: Int, net: EngineNetwork): Int {
        val library = lib ?: return START_ERR_OTHER
        val canonical = TgProxySecret.normalize(secret) ?: return START_ERR_OTHER
        val cfgRc = configure(context, s, net)
        if (cfgRc != START_OK) return cfgRc
        started = false
        val rc = runCatching {
            library.StartProxy(host, port, DC_IPS, canonical, flag(s.tgProxyVerbose))
        }.getOrElse { START_ERR_OTHER }
        if (rc == START_OK) {
            started = true
            runCatching { library.WarmupWsPool() }
            runCatching { library.GetMtprotoListenPort() }
        }
        return rc
    }

    fun stop(): Int {
        started = false
        return runCatching { lib?.StopProxy() ?: -1 }.getOrDefault(-1)
    }

    fun notifyLifecycle(action: Int, net: EngineNetwork, s: AppSettings) {
        val library = lib ?: return
        generation = net.generation
        screenOn = net.screenOn
        powerSave = net.powerSave
        when (action) {
            LIFECYCLE_SCREEN_STATE -> {
                runCatching { library.SetScreenState(flag(net.screenOn), flag(net.powerSave)) }
                runCatching {
                    library.SetBatteryQoSLevel(MirrlyConfig.resolveBatteryQos(s.tgProxyBatteryQos, net.screenOn, net.powerSave))
                }
            }
            LIFECYCLE_SCREEN_WAKEUP -> {
                runCatching { library.SetScreenState(1, flag(net.powerSave)) }
                runCatching {
                    library.SetBatteryQoSLevel(MirrlyConfig.resolveBatteryQos(s.tgProxyBatteryQos, true, net.powerSave))
                }
                runCatching { library.OnScreenWakeup() }
                runCatching { library.WarmupWsPool() }
            }
            LIFECYCLE_NETWORK_HANDOVER -> {
                runCatching { library.SetNetworkGeneration(net.generation) }
                runCatching { MirrlyConfig.applyNetworkProfile(library, net, s) }
                runCatching { library.SetIpv6OnlyNetwork(flag(net.ipv6Only)) }
                runCatching { library.SetZombiePoolMaxAgeSecs(MirrlyConfig.resolveZombieAge(s, net.isMobile)) }
                runCatching { library.SetScreenState(flag(net.screenOn), flag(net.powerSave)) }
                runCatching { library.SetBatteryQoSLevel(MirrlyConfig.resolveBatteryQos(s.tgProxyBatteryQos, net.screenOn, net.powerSave)) }
                runCatching { library.SoftHandoverReconnect() }
            }
            LIFECYCLE_NETWORK_OFFLINE -> runCatching { library.SuspendNetworkSockets() }
        }
    }

    fun pushPowerTelemetry(context: Context) {
        val library = lib ?: return
        if (!started) return
        val pm = context.getSystemService(PowerManager::class.java)
        val bm = context.getSystemService(BatteryManager::class.java)
        val battery = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm?.currentThermalStatus ?: 0 else 0
        val rawMicroAmps = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        }.getOrDefault(0)
        val currentMa = if (charging) 0 else (kotlin.math.abs(rawMicroAmps) / 1000).coerceIn(0, 6000)
        runCatching {
            library.SetDevicePowerTelemetry(
                thermal.coerceIn(0, 6),
                tempTenths.coerceIn(-400, 1200),
                currentMa,
                0,
                flag(charging),
            )
        }
    }

    fun secretWithPrefix(secret: String, tls: Boolean): String {
        if (started) {
            val native = readString { it.GetSecretWithPrefix() }
            if (native.isNotBlank()) return native
        }
        val clean = secret.trim().lowercase()
        val base = when {
            rawSecretRegex.matches(clean) -> clean
            clean.startsWith("dd") && clean.length == 34 -> clean.substring(2)
            else -> clean
        }
        return when {
            clean.startsWith("ee") && clean.length >= 36 -> clean
            clean.startsWith("dd") && !tls -> clean
            tls -> "ee$base$DEFAULT_FAKE_TLS_DOMAIN_HEX"
            else -> "dd$base"
        }
    }

    private val rawSecretRegex = Regex("^[0-9a-f]{32}$")

    fun lastStartError(): String = readString { it.GetLastStartError() }

    fun stats(): String {
        val raw = readString { it.GetStats() }
        val json = readString { it.GetStatsJson() }
        return when {
            json.startsWith("{") && json != "{}" -> json
            raw.isNotBlank() -> raw
            else -> json
        }
    }

    fun resetNetworkSockets() {
        runCatching { lib?.ResetNetworkSockets() }
    }

    fun suspendNetworkSockets() {
        runCatching { lib?.SuspendNetworkSockets() }
    }

    fun emergencyKillAllSockets() {
        runCatching { lib?.EmergencyKillAllSockets() }
    }
}
