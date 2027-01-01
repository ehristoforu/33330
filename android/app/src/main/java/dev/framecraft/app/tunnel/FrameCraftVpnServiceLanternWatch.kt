package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.os.SystemClock
import dev.framecraft.app.R
import dev.framecraft.app.connect.PsiphonWarpBridge
import dev.framecraft.app.connect.LanternApi
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.WarpEngine
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startLanternStats(session: Int) {
    thread(name = "framecraft-lantern-stats", isDaemon = true) {
        while (!stopping && modeOn && !baseStale(session)) {
            if (!sleepQuietly(if (screenInteractive()) 4000L else 10_000L)) return@thread
            val counters = LanternApi.trafficCountersOrNull() ?: continue
            Telemetry.onTorBytes(counters.first, counters.second)
        }
    }
}

internal fun FrameCraftVpnService.startLanternWatchdog(session: Int) {
    watchdog?.interrupt()
    watchdog = thread(name = "framecraft-lantern-watch", isDaemon = true) {
        while (!stopping && modeOn && !baseStale(session)) {
            if (!sleepQuietly(30_000L)) break
            if (stopping || !modeOn || baseStale(session)) break
            if (psiphonWarp) {
                val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull()
                val phase = status?.optString("phase").orEmpty()
                val errCode = status?.optString("errorCode").orEmpty().let { if (it == "null") "" else it }
                if (!PsiphonWarpBridge.isRunning() || status == null || phase == "error" || errCode.isNotBlank()) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_warp_kanal_ostanovilsya))
                    break
                }
            }
            if (!screenInteractive()) {
                if (!LanternEngine.isSessionActive() && !LanternEngine.isRunning) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_soedinenie_ostanovilos))
                    break
                }
                continue
            }
            if (!LanternEngine.isRunning || !LanternEngine.isSocksReady()) {
                if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_soedinenie_ne_otvechaet))
                break
            }
        }
    }
}

internal fun FrameCraftVpnService.startLanternVerification(session: Int) {
    thread(name = "framecraft-lantern-verify", isDaemon = true) {
        val deadline = SystemClock.elapsedRealtime() + LANTERN_VERIFY_TIMEOUT_MS
        var verified = false
        while (!stopping && !userStopped && modeOn && !baseStale(session) && SystemClock.elapsedRealtime() < deadline) {
            if (lanternSocksReachable()) {
                verified = true
                break
            }
            if (!sleepQuietly(LANTERN_VERIFY_INTERVAL_MS)) break
        }
        if (stopping || userStopped || !modeOn || baseStale(session)) return@thread
        if (verified) {
            lanternVerified = true
            CoreController.log(UiText.get(R.string.ui_lantern_proverka_trafika_proydena))
            return@thread
        }
        fatal(UiText.get(R.string.ui_lantern_soedinenie_ne_propuskaet_trafik))
    }
}

internal fun FrameCraftVpnService.lanternSocksReachable(): Boolean {
    val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", LanternEngine.SOCKS_PORT))
    for (url in LANTERN_PROBE_URLS) {
        val reachable = runCatching {
            val connection = URL(url).openConnection(proxy) as HttpURLConnection
            try {
                connection.connectTimeout = LANTERN_PROBE_TIMEOUT_MS
                connection.readTimeout = LANTERN_PROBE_TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.requestMethod = "GET"
                connection.useCaches = false
                connection.responseCode in 200..399
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
        if (reachable) return true
    }
    return false
}
