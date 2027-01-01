package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.WarpEngine
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.data.AppSettings
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.screenInteractive(): Boolean {
    val pm = getSystemService(PowerManager::class.java)
    return (pm?.isInteractive ?: true) && pm?.isDeviceIdleMode != true
}

internal fun FrameCraftVpnService.acquireLocks(s: AppSettings) {
    releaseLocks()
    if (!screenInteractive()) return
    if (s.wakeLockEnabled) {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "framecraft:tunnel").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }
    if (s.wifiLockEnabled) {
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "framecraft:wifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }
    if (s.wakeLockEnabled && wakeLock != null) {
        lockRenew = thread(name = "framecraft-lock-renew", isDaemon = true) {
            while (!stopping && !userStopped) {
                if (!sleepQuietly(WAKE_LOCK_RENEW_MS)) return@thread
                if (!screenInteractive()) continue
                if (wakeLock?.isHeld == true) runCatching { wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
            }
        }
    }
}

internal fun FrameCraftVpnService.onTunUp() {
    reconnectAttempt = 0
    val n = defaultNetwork ?: physicalNetwork()
    if (n != null) {
        defaultNetwork = n
        lastNetKey = transportKey(n)
        if (systemUnderlying()) {
            runCatching { setUnderlyingNetworks(null) }
        } else {
            runCatching { setUnderlyingNetworks(arrayOf(n)) }
        }
    }
}

internal fun FrameCraftVpnService.isVpnNetwork(network: Network): Boolean = runCatching {
    getSystemService(ConnectivityManager::class.java)
        ?.getNetworkCapabilities(network)
        ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}.getOrDefault(false)

internal fun FrameCraftVpnService.physicalNetwork(): Network? = runCatching {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return null
    val active = cm.activeNetwork
    if (active != null && !isVpnNetwork(active)) {
        val c = cm.getNetworkCapabilities(active)
        if (c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return active
    }
    cm.allNetworks.filter { n ->
        val c = cm.getNetworkCapabilities(n)
        c != null && !isVpnNetwork(n) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.maxByOrNull { n ->
        val c = cm.getNetworkCapabilities(n)
        var score = 0
        if (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) score += 100
        when {
            c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> score += 40
            c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> score += 30
            c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> score += 20
        }
        score
    }
}.getOrNull()

internal fun FrameCraftVpnService.releaseLocks() {
    lockRenew?.interrupt()
    lockRenew = null
    runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
    wakeLock = null
    runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    wifiLock = null
}

internal fun FrameCraftVpnService.recoverAfterSleep() {
    screenOffAt = 0L
    if (stopping || userStopped) return
    val s = currentSettings()
    val alive = tunnelAlive()
    if (!alive) return
    acquireLocks(s)
    CoreController.log(UiText.get(R.string.ui_lifecycle_probuzhdenie_posle_sna_obnovlenie_seti))
    runCatching { refreshNetwork() }
    if (!networkDown) runCatching { TgProxy.onNetworkChanged() }
    if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) {
        notifyMozillaNetwork(true)
    } else if (activeModeKey == BaseModeCatalog.PSIPHON && modeOn) {
        scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
    } else if (activeModeKey == BaseModeCatalog.LANTERN && modeOn && !LanternEngine.isSessionActive()) {
        scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
    }
    if (modeOn && masqueSession) {
        underlyingGen += 1
        runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
        runCatching { MasqueNativeEngine.nativeRequestRecovery() }
    } else if (modeOn && WarpEngine.isRunning()) {
        WarpEngine.stop()
        scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
    }
    if (hevOn && (s.netMode == "tor" || torProfile?.carrier == "tor")) {
        thread(name = "framecraft-wake-tor", isDaemon = true) {
            if (!stopping && hevOn && dev.framecraft.app.tor.TorEngine.probe(6000) == null) {
                reconnectTor(UiText.get(R.string.ui_probuzhdenie_posle_sna))
            }
        }
    }
    if (CoreController.isRunning()) runCatching { CoreController.feedLine("PROBE") }
}

internal fun FrameCraftVpnService.tunnelAlive(): Boolean =
    CoreController.isRunning() || hevOn || baseOn || BaseEngine.isRunning() ||
        CarrierManager.isRunning() || TotsRunner.isRunning() || modeOn || tun != null

internal fun FrameCraftVpnService.registerIdleReceiver() {
    if (idleReceiver != null) return
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action
            val pm = getSystemService(PowerManager::class.java)
            if (action == Intent.ACTION_SCREEN_OFF) {
                screenOffAt = System.currentTimeMillis()
                releaseLocks()
                runCatching { TgProxy.onScreenState(false, pm?.isPowerSaveMode == true) }
                return
            }
            val wokeFromDoze = action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && pm?.isDeviceIdleMode == false
            val wake = action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT || wokeFromDoze
            if (wake) {
                val powerSave = pm?.isPowerSaveMode == true || pm?.isDeviceIdleMode == true
                runCatching { TgProxy.onScreenState(true, powerSave) }
                if (!stopping && !userStopped && tunnelAlive()) acquireLocks(currentSettings())
                val offAt = screenOffAt
                val mozillaWake = activeModeKey == BaseModeCatalog.MOZILLA && modeOn
                if (wokeFromDoze || mozillaWake || (offAt > 0L && System.currentTimeMillis() - offAt >= 15_000L)) {
                    recoverAfterSleep()
                }
                return
            }
            if (stopping || userStopped) return
            val alive = tunnelAlive()
            if (!alive) return
            if (action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && pm?.isDeviceIdleMode == true) {
                releaseLocks()
                return
            }
            if (action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_DATE_CHANGED ||
                action == Intent.ACTION_TIMEZONE_CHANGED
            ) {
                CoreController.log(UiText.get(R.string.ui_lifecycle_izmenilos_vremya_obnovlenie_seti))
                runCatching { refreshNetwork() }
                if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) notifyMozillaNetwork(true)
                if (masqueActive()) runCatching { MasqueNativeEngine.nativeRequestRecovery() }
                if (CoreController.isRunning()) runCatching { CoreController.feedLine("PROBE") }
                return
            }
            if (pm?.isDeviceIdleMode == false && CoreController.isRunning()) CoreController.feedLine("PROBE")
        }
    }
    val filter = IntentFilter().apply {
        addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_USER_PRESENT)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    runCatching {
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    idleReceiver = receiver
}
