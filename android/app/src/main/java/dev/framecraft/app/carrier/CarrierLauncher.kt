package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreController
import java.io.File
import java.net.DatagramSocket
import java.net.ServerSocket

internal class CarrierLaunch(
    val profile: Profile,
    val kind: CarrierKind,
    val process: CarrierProcess,
    val dir: File,
    val tcpPort: Int,
    val creds: CarrierBridgeCredentials,
) {
    fun close() {
        runCatching { process.stop() }
        runCatching { dir.deleteRecursively() }
    }
}

internal object CarrierLauncher {
    fun createLaunch(context: Context, profile: Profile, dns: List<String>): CarrierLaunch {
        val kind = NativeCarrierRegistry.kindForProfile(profile)
            ?: error(UiText.get(R.string.ui_native_carrier_dlya_protokola_ne_podderzhivaetsy, profile.protocol))
        require(kind != CarrierKind.TOTS) { UiText.get(R.string.ui_tots_zapuskaetsya_cherez_sistemnyy_tun_servis) }
        val binary = NativeCarrierRegistry.executable(context, kind)
            ?: error(UiText.get(R.string.ui_biblioteka_ne_naydena_protokol, kind.executable, kind.protocol))
        val tcpPort = ServerSocket(0).use { it.localPort }
        val udpPort = DatagramSocket(0).use { it.localPort }
        val creds = if (kind == CarrierKind.JOREY) CarrierBridgeCredentials("", "") else CarrierBridgeCredentials.fresh()
        val launchProfile = VkTokenRefresh.prepare(context, profile)
        val dir = File(context.noBackupFilesDir, "carriers/${kind.protocol}-${System.nanoTime()}")
        if (!dir.mkdirs() && !dir.isDirectory) error(UiText.get(R.string.ui_ne_udalos_sozdat_katalog_carrier))
        try {
            val stateDir = File(dir, "state").apply { mkdirs() }
            val freeturnState = if (kind == CarrierKind.FREETURN || kind == CarrierKind.FREETURN_TCP) {
                File(dir, "freeturn").apply { mkdirs() }
            } else {
                stateDir
            }
            val speedMode = dev.framecraft.app.data.FrameCraftStore(context).load().settings.dnsSpeedMode
            val config = NativeCarrierRegistry.buildConfig(
                profile = launchProfile,
                socksPort = tcpPort,
                udpPort = udpPort,
                credentials = creds,
                dns = dns,
                deviceId = profile.id,
                systemDns = dns,
                stateDir = freeturnState.absolutePath,
                privateDir = context.noBackupFilesDir.absolutePath,
                resolverPool = DnsResolverPool.load(context),
                speedMode = speedMode,
            )
            val isDns = NativeCarrierRegistry.isDnsProtocol(profile.protocol)
            if (isDns) CoreController.log(UiText.get(R.string.ui_speed_rezhim, kind.protocol, speedMode))
            val onLog: (String) -> Unit = { line ->
                if (line.isNotBlank()) {
                    if (isDns) dev.framecraft.app.dns.DnsTelemetry.onLine(line)
                    else CoreController.log("[${kind.protocol}] $line")
                }
            }
            val cp = CarrierProcess.start(binary, kind, config, dir, onLog = onLog).getOrElse { e ->
                runCatching { dir.deleteRecursively() }
                throw e
            }
            return CarrierLaunch(launchProfile, kind, cp, dir, tcpPort, creds)
        } catch (t: Throwable) {
            runCatching { dir.deleteRecursively() }
            throw t
        }
    }

    fun awaitReady(launch: CarrierLaunch, timeoutMs: Long, isCancelled: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isCancelled()) return false
            if (launch.process.fatalReason.isNotBlank()) return false
            if (!launch.process.isAlive()) return false
            if (SocksProbe.handshake(launch.tcpPort, launch.creds.username, launch.creds.password)) return true
            try {
                Thread.sleep(120)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    fun failureReason(launch: CarrierLaunch, timeoutMs: Long): String {
        val reason = launch.process.lastError.ifBlank { launch.process.fatalReason }
        return reason.ifBlank { CarrierOutput.timeoutReason(timeoutMs) }
    }

}
