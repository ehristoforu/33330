package dev.framecraft.app.tunnel
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LocalServerSocket
import android.net.Network
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.PsiphonService
import dev.framecraft.app.connect.PsiphonSocksFront
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.WarpEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.connect.AetherEngine
import dev.framecraft.app.carrier.TotsSession
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.xray.XrayRuntime
import dev.framecraft.app.xray.XraySession
import dev.framecraft.app.dns.DnsRouter
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class FrameCraftVpnService : VpnService(), MasqueServiceCallback {

    internal var tun: ParcelFileDescriptor? = null
    internal var bridge: TunBridge? = null
    @Volatile internal var hevOn = false
    @Volatile internal var aetherLaunch: AetherEngine.Launch? = null
    @Volatile internal var baseOn = false
    @Volatile internal var modeOn = false
    @Volatile internal var masqueSession = false
    @Volatile internal var psiphonWarp = false
    @Volatile internal var stopping = false
    @Volatile internal var networkDown = false
    @Volatile internal var reconnecting = false
    internal var torProfile: Profile? = null
    internal var watchdog: Thread? = null
    internal var netCallback: ConnectivityManager.NetworkCallback? = null
    internal val networkLock = Any()
    @Volatile internal var defaultNetwork: Network? = null
    @Volatile internal var lastNetKey = ""
    @Volatile internal var lastLinkKey = ""
    @Volatile internal var screenOffAt = 0L
    @Volatile internal var netGen = 0
    @Volatile internal var underlyingGen = 1L
    @Volatile internal var modeUnderlyingSystem = false
    @Volatile internal var hybridFallbackUsed = false
    @Volatile internal var chainFallbackUsed = false
    @Volatile internal var hybridEnrollStarted = false
    @Volatile internal var activeModeKey = ""
    internal val reconnectGen = java.util.concurrent.atomic.AtomicLong(0L)
    internal var wakeLock: PowerManager.WakeLock? = null
    internal var wifiLock: WifiManager.WifiLock? = null
    internal var lockRenew: Thread? = null
    internal var reconnectThread: Thread? = null
    internal var idleReceiver: BroadcastReceiver? = null
    internal var protectServer: LocalServerSocket? = null
    internal var protectThread: Thread? = null
    @Volatile internal var protectStopped = false
    internal var appSettings: AppSettings? = null
    @Volatile internal var userStopped = false
    internal var reconnectAttempt = 0
    internal var blockerTun: ParcelFileDescriptor? = null
    @Volatile internal var blocking = false
    @Volatile internal var totsSession: TotsSession? = null
    @Volatile internal var xraySession: XraySession? = null
    @Volatile internal var xrayAlive = -1
    @Volatile internal var xrayProbeFailures = 0
    @Volatile internal var xrayForceRefresh = false
    @Volatile internal var baseActiveId = ""
    @Volatile internal var baseRotating = false
    @Volatile internal var baseRotateFailedAt = 0L
    @Volatile internal var baseSession = 0
    @Volatile internal var baseWatchSession = 0
    @Volatile internal var lanternHealthRecovery = false
    @Volatile internal var lanternVerified = false
    @Volatile internal var lanternDeaths = 0
    @Volatile internal var dnsActiveId = ""
    @Volatile internal var dnsSession = 0
    @Volatile internal var dnsRotating = false
    internal val control = Executors.newSingleThreadExecutor { r ->
        Thread(r, "framecraft-service-control").apply { isDaemon = true }
    }
    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val lifecycleSeq = AtomicLong(0L)
    internal val nativeLock = Any()

    override fun onCreate() {
        super.onCreate()
        initializeService()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        handleStartCommand(intent)

    override fun protectAndBindSocket(fd: Int, expectedGeneration: Long, requireVpnProtection: Boolean): Int {
        if (fd < 0) return MasqueServiceCallback.BIND_REJECTED
        if (expectedGeneration > 0L && expectedGeneration != getUnderlyingNetworkGeneration()) {
            return MasqueServiceCallback.BIND_STALE
        }
        val protected = runCatching { protect(fd) }.getOrDefault(false)
        if (requireVpnProtection && !protected) return MasqueServiceCallback.BIND_REJECTED
        val net = defaultNetwork
        if (net != null) {
            val bound = runCatching {
                ParcelFileDescriptor.fromFd(fd).use { dup -> net.bindSocket(dup.fileDescriptor) }
                true
            }.getOrDefault(false)
            if (!bound) return MasqueServiceCallback.BIND_STALE
        }
        return MasqueServiceCallback.BIND_BOUND
    }

    override fun getUnderlyingFamilyMask(): Int =
        MasqueServiceCallback.FAMILY_MASK_IPV4 or MasqueServiceCallback.FAMILY_MASK_IPV6

    override fun getUnderlyingNetworkGeneration(): Long = underlyingGen

    override fun resolveUnderlyingHost(host: String): Array<String> {
        val clean = host.trim()
        if (clean.isEmpty()) return emptyArray()
        val net = defaultNetwork
        return runCatching {
            val list = if (net != null) net.getAllByName(clean) else InetAddress.getAllByName(clean)
            list.mapNotNull { it.hostAddress }.distinct().toTypedArray()
        }.getOrDefault(emptyArray())
    }

    override fun onIdentityRefreshed(portableJsonBytes: ByteArray): Boolean {
        if (portableJsonBytes.isEmpty()) return false
        return runCatching {
            ModeSecrets.saveMasqueIdentity(this, String(portableJsonBytes, Charsets.UTF_8))
            true
        }.getOrDefault(false)
    }

    @Synchronized
    internal fun stopTunnel(preserveError: Boolean) {
        val wasMozilla = activeModeKey == BaseModeCatalog.MOZILLA
        val wasPsiphon = activeModeKey == BaseModeCatalog.PSIPHON
        val wasLantern = activeModeKey == BaseModeCatalog.LANTERN
        stopping = true
        runCatching { DnsRouter.stop() }
        synchronized(this) {
            baseSession += 1
            dnsSession += 1
        }
        dnsRotating = false
        dnsActiveId = ""
        synchronized(networkLock) {
            netGen += 1
            networkDown = false
            defaultNetwork = null
            lastNetKey = ""
            runCatching { setUnderlyingNetworks(null) }
        }
        closeBlocker()
        releaseLocks()
        watchdog?.interrupt()
        watchdog = null
        synchronized(nativeLock) {
            val hadHev = hevOn
            hevOn = false
            baseOn = false
            PsiphonSocksFront.stop()
            stopDnsHttpProxy()
            if (hadHev) runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
            runCatching { BaseEngine.stop() }
            runCatching { WarpEngine.stop() }
            stopPsiphonWarp()
            runCatching { WarpEngine.stopMasque() }
            runCatching { AetherEngine.stop(aetherLaunch) }
            aetherLaunch = null
            modeOn = false
            masqueSession = false
            modeUnderlyingSystem = false
            hybridFallbackUsed = false
            chainFallbackUsed = false
            hybridEnrollStarted = false
            activeModeKey = ""
            baseActiveId = ""
            val currentBridge = bridge
            bridge = null
            runCatching { currentBridge?.stop() }
            CoreController.onWgConf = null
            runCatching { dev.framecraft.app.tor.TorRouter.stop() }
            runCatching { dev.framecraft.app.tor.TorEngine.hardStop(this) }
            runCatching { CarrierManager.stop() }
            totsSession = null
            runCatching { TotsRunner.stop() }
            xraySession = null
            xrayAlive = -1
            xrayProbeFailures = 0
            runCatching { XrayRuntime.stop() }
            runCatching { tun?.close() }
            tun = null
            lanternHealthRecovery = false
            lanternVerified = false
            lanternDeaths = 0
            ProbeRunner.reset()
        }
        if (wasMozilla) MozillaService.disconnectVpn()
        if (wasPsiphon) runCatching { PsiphonService.stop() }
        if (wasLantern) runCatching { LanternEngine.shutdown() }
        runCatching { CoreController.stop(preserveError = preserveError) }
    }

    override fun onRevoke() {
        handleRevoke()
    }

    override fun onDestroy() {
        shutdownService()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        handleTaskRemoved()
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        @Volatile var serviceRunning: Boolean = false
        @Volatile internal var activeInstance: FrameCraftVpnService? = null
        private const val PREF_STATE = "framecraft_vpn_state"
        private const val KEY_DESIRED = "desired_running_v1"

        fun setDesiredRunning(context: Context, desired: Boolean) {
            context.applicationContext
                .getSharedPreferences(PREF_STATE, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DESIRED, desired).apply()
        }

        fun wasDesiredRunning(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREF_STATE, Context.MODE_PRIVATE)
                .getBoolean(KEY_DESIRED, false)

        fun protectExternalFd(fd: Int): Boolean {
            if (fd < 0) return false
            if (!serviceRunning) return true
            val svc = activeInstance ?: return false
            return runCatching { svc.protect(fd) }.getOrDefault(false)
        }
        const val ACTION_START = "dev.framecraft.app.START"
        const val ACTION_STOP = "dev.framecraft.app.STOP"
        const val ACTION_UNBLOCK = "dev.framecraft.app.UNBLOCK"
    }
}
