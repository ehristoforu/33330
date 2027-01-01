package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.content.SharedPreferences
import ca.psiphon.PsiphonTunnel
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.Telemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val KEY_EXIT_REGION = "last_exit_region"
private const val KEY_EXIT_IP = "last_ip"

internal fun psiphonHandleSocksPort(gen: Int, port: Int) {
    if (gen != PsiphonService.generation) return
    PsiphonService.socksPort = port
    PsiphonService.update { it.copy(socksPort = port) }
    CoreController.log(UiText.get(R.string.ui_psiphon_socks_server_na_portu, port))
}

internal fun psiphonHandleConnecting(gen: Int) {
    if (gen != PsiphonService.generation) return
    CoreController.log(UiText.get(R.string.ui_psiphon_podklyuchenie))
}

internal fun psiphonHandleConnected(gen: Int) {
    if (gen != PsiphonService.generation) return
    PsiphonService.lock.withLock {
        PsiphonService.connected = true
        PsiphonService.signal.signalAll()
    }
}

internal fun psiphonHandleExiting(gen: Int) {
    if (gen != PsiphonService.generation) return
    val wasConnected: Boolean
    PsiphonService.lock.withLock {
        PsiphonService.exited = true
        wasConnected = PsiphonService.connected
        PsiphonService.connected = false
        PsiphonService.signal.signalAll()
    }
    if (wasConnected && !PsiphonService.cancelled) {
        CoreController.log(UiText.get(R.string.ui_psiphon_kanal_ostanovilsya))
        PsiphonService.update { it.copy(connected = false, error = UiText.get(R.string.ui_kanal_ostanovilsya)) }
        val callback = PsiphonService.onLost
        if (callback != null) {
            Thread({ callback() }, "framecraft-psiphon-lost").apply { isDaemon = true }.start()
        }
    }
}

internal fun psiphonHandleRegion(gen: Int, region: String) {
    if (gen != PsiphonService.generation || region.isBlank()) return
    CoreController.log(UiText.get(R.string.ui_psiphon_region_vyhoda, region, PsiphonRegions.name(region)))
    PsiphonService.prefs?.edit()?.putString(KEY_EXIT_REGION, region.uppercase())?.apply()
    PsiphonService.update { it.copy(exitRegion = region) }
}

internal fun psiphonHandleRegions(gen: Int, regions: List<String>) {
    if (gen != PsiphonService.generation || regions.isEmpty()) return
    val context = PsiphonService.appContext
    if (context != null) PsiphonRegions.remember(context, regions)
    PsiphonService.update { it.copy(availableRegions = regions.distinct().sorted()) }
}

internal fun psiphonHandleClientAddress(gen: Int, address: String) {
    if (gen != PsiphonService.generation || address.isBlank()) return
    CoreController.log(UiText.get(R.string.ui_psiphon_adres_vyhoda, address))
    PsiphonService.prefs?.edit()?.putString(KEY_EXIT_IP, address)?.apply()
}

internal fun psiphonHandleHomepage(gen: Int, homepage: String) {
    if (gen != PsiphonService.generation || homepage.isBlank()) return
    CoreController.log(UiText.get(R.string.ui_psiphon_domashnyaya_stranitsa, homepage))
}

internal fun psiphonHandleClientRegion(gen: Int, region: String) {
    if (gen != PsiphonService.generation || region.isBlank()) return
    CoreController.log(UiText.get(R.string.ui_psiphon_klientskiy_region, region))
}

internal fun psiphonHandleBytes(gen: Int, sent: Long, received: Long) {
    if (gen != PsiphonService.generation) return
    if (sent <= 0 && received <= 0) return
    val totalTx = PsiphonService.tx.addAndGet(sent.coerceAtLeast(0L))
    val totalRx = PsiphonService.rx.addAndGet(received.coerceAtLeast(0L))
    Telemetry.onTorBytes(totalTx, totalRx)
}

internal fun psiphonHandleDiagnostic(gen: Int, message: String) {
    if (gen != PsiphonService.generation) return
    if (message.contains("s0 proxy accept error") &&
        (message.contains("0x03, not 0x01") || message.contains("command was 0x05"))
    ) return
    if (message.startsWith("ActiveTunnel:")) {
        val protocol = runCatching {
            org.json.JSONObject(message.substringAfter("ActiveTunnel:").trim()).optString("protocol")
        }.getOrDefault("")
        if (protocol.isNotBlank()) {
            PsiphonService.activeProtocol = protocol
            PsiphonService.update { it.copy(protocol = protocol) }
            CoreController.log(UiText.get(R.string.ui_psiphon_aktivnyy_protokol, protocol))
        }
        return
    }
    if (message.contains("inproxy: selected broker")) {
        PsiphonService.inproxyInUse = true
    }
    if (message.contains("error", ignoreCase = true) || message.contains("warn", ignoreCase = true)) {
        CoreController.log("[psiphon] ${message.take(300)}")
    }
}
