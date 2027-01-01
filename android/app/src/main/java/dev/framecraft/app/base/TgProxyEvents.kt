package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.PowerManager
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

internal fun tgProxyOnNetworkHandover(context: Context, s: AppSettings, snapshot: PhysicalNetworkSnapshot) {
    if (!TgProxy.running) return
    val pm = context.getSystemService(PowerManager::class.java)
    val doze = pm?.isDeviceIdleMode == true
    val net = EngineNetwork(
        isMobile = snapshot.isMobile,
        ipv6Only = snapshot.ipv6Only,
        screenOn = (pm?.isInteractive ?: true) && !doze,
        powerSave = (pm?.isPowerSaveMode ?: false) || doze,
        generation = snapshot.generation,
    )
    TgProxy.lastNetwork = net
    MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_NETWORK_HANDOVER, net, s)
}

internal fun tgProxyOnNetworkOffline() {
    if (!TgProxy.running) return
    MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_NETWORK_OFFLINE, TgProxy.lastNetwork, AppSettings())
}

internal fun tgProxyOnScreenState(on: Boolean, powerSave: Boolean = false, s: AppSettings = AppSettings()) {
    if (!TgProxy.running) return
    val net = TgProxy.lastNetwork.copy(screenOn = on, powerSave = powerSave)
    TgProxy.lastNetwork = net
    MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_SCREEN_STATE, net, s)
}

internal fun tgProxyOnScreenWakeup(powerSave: Boolean, s: AppSettings) {
    if (!TgProxy.running) return
    val net = TgProxy.lastNetwork.copy(screenOn = true, powerSave = powerSave)
    TgProxy.lastNetwork = net
    MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_SCREEN_WAKEUP, net, s)
}

internal fun tgProxyOnNetworkChanged() {
    if (!TgProxy.running) return
    MirrlyEngine.resetNetworkSockets()
}
