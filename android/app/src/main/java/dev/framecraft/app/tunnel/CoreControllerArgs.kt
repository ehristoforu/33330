package dev.framecraft.app.tunnel

import android.content.Context
import android.provider.Settings
import dev.framecraft.app.data.Profile
import java.io.File

internal fun CoreController.buildCoreArgsImpl(
    ctx: Context,
    p: Profile,
    listenPort: Int,
    logLevel: String,
    diag: Boolean = false,
    keepAliveSeconds: Int = 0,
    probeEnabled: Boolean = true,
    probeAuto: Boolean = true,
): List<String> {
    val bin = File(ctx.applicationInfo.nativeLibraryDir, "libframecraft.so")
    val deviceId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "android"
    val useWg = p.mode == "wg" && (p.carrier == "turn" || p.carrier == "direct")
    val args = mutableListOf(
        bin.absolutePath,
        "-mode", if (useWg) "wg" else "raw",
        "-listen", "127.0.0.1:$listenPort",
        "-carrier", p.carrier,
        "-provider", p.provider,
        "-auth-mode", p.authMode,
        "-server", "${p.server.host}:${p.server.port}",
        "-invite", p.invite,
        "-obfs", p.obfs,
        "-wrap-salt", p.wrapSalt,
        "-workers", p.workers.toString(),
        "-transport", p.transport,
        "-device-id", deviceId,
        "-password-stdin",
        "-log-level", logLevel,
        "-dns-servers", dev.framecraft.app.network.FrameCraftNetworkHelper.dnsServers(ctx).joinToString(","),
    )
    if (p.server.rawPort > 0) args += listOf("-raw-port", p.server.rawPort.toString())
    if (keepAliveSeconds > 0) args += listOf("-keepalive", keepAliveSeconds.toString())
    if (!probeEnabled) args += listOf("-probe=false")
    if (!probeAuto) args += listOf("-probe-auto=false")
    if (diag) args += "-diag"
    if (useWg) {
        args += listOf("-tun-sock", tunSockPath(ctx))
    }
    if (p.jitsiRoom.isNotBlank()) args += listOf("-jitsi-room", p.jitsiRoom)
    if (p.turnUrls.isNotEmpty()) args += listOf("-turn-urls", p.turnUrls.joinToString(","))
    if (p.turnUser.isNotBlank()) args += listOf("-turn-user", p.turnUser)
    if (p.turnPass.isNotBlank()) args += listOf("-turn-pass", p.turnPass)
    if (p.s3.endpoint.isNotBlank()) {
        args += listOf(
            "-s3-endpoint", p.s3.endpoint,
            "-s3-region", p.s3.region,
            "-s3-bucket", p.s3.bucket,
            "-s3-prefix", p.s3.prefix,
            "-s3-access", p.s3.accessKey,
            "-s3-secret", p.s3.secretKey,
        )
    }
    if (p.room.url.isNotBlank()) {
        args += listOf("-room-url", p.room.url)
        if (p.room.roomId.isNotBlank()) args += listOf("-room-id", p.room.roomId)
        if (p.room.token.isNotBlank()) args += listOf("-room-token", p.room.token)
    }
    return args
}
