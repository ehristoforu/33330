package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import java.io.File
import java.io.FileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal object PsiphonWarpBridge {
    private const val SOCKET_NAME = "framecraft_psiphon_warp"
    private const val READY_TIMEOUT_MS = 15_000L
    private const val MTU = "1280"
    private val lock = Any()
    @Volatile private var process: Process? = null
    @Volatile private var socketFd: FileDescriptor? = null
    @Volatile private var port = 0

    fun isRunning(): Boolean = process?.isAlive == true && port > 0

    fun start(context: Context, settings: AppSettings, callback: MasqueServiceCallback): Result<Int> = runCatching {
        stop()
        if (!MasqueNativeEngine.ensureLoaded()) error(UiText.get(R.string.ui_biblioteka_masque_ne_zagruzhena))
        val bin = File(context.applicationInfo.nativeLibraryDir, "libframecraft_base.so")
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_l3_socks_ne_ustanovlen))
        val identity = WarpEngine.startMasque(context, android.os.Build.MODEL ?: "Android").getOrThrow()
        val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(identity) }.getOrNull().orEmpty()
        val (v4Raw, v6Raw) = WarpEngine.extractIdentityAddress(inspected.ifBlank { identity })
        val v4 = v4Raw.ifBlank { "172.16.0.2" }
        val v4Only = settings.warpIpv4Only || v6Raw.isNullOrBlank()
        val v6 = if (v4Only) "" else v6Raw.orEmpty()
        val proc = ProcessBuilder(
            bin.absolutePath,
            "l3-socks",
            "-tun-sock",
            SOCKET_NAME,
            "-listen",
            "127.0.0.1:0",
            "-ipv4",
            v4,
            "-ipv6",
            v6,
            "-dns",
            dnsServers(settings, v4Only).joinToString(","),
            "-mtu",
            MTU,
        ).redirectErrorStream(true).start()
        synchronized(lock) { process = proc }
        val ready = CountDownLatch(1)
        thread(name = "framecraft-psiphon-warp-log", isDaemon = true) {
            try {
                proc.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("READY|port=")) {
                            val bound = line.substringAfter("port=").trim().toIntOrNull() ?: 0
                            if (bound > 0) {
                                synchronized(lock) { if (process === proc) port = bound }
                                CoreController.log("[psiphon-warp] L3-SOCKS 127.0.0.1:$bound")
                                ready.countDown()
                            }
                        } else if (line.isNotBlank()) {
                            CoreController.log("[psiphon-warp] $line")
                        }
                    }
                }
            } catch (t: Throwable) {
                CoreController.log(UiText.get(R.string.ui_psiphon_warp_log, t.message ?: t.javaClass.simpleName))
            } finally {
                ready.countDown()
                synchronized(lock) {
                    if (process === proc) {
                        process = null
                        port = 0
                    }
                }
            }
        }
        val fds = arrayOf(FileDescriptor(), FileDescriptor())
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_DGRAM, 0, fds[0], fds[1])
        listOf(fds[0], fds[1]).forEach { fd ->
            runCatching { Os.fcntlInt(fd, OsConstants.F_SETFD, OsConstants.FD_CLOEXEC) }
                .onFailure { CoreController.log("[psiphon-warp] cloexec: ${it.message ?: it.javaClass.simpleName}") }
        }
        val engineFd = fds[0]
        val bridgeFd = fds[1]
        synchronized(lock) { socketFd = engineFd }
        val sent = try {
            val pfd = ParcelFileDescriptor.dup(bridgeFd)
            try {
                CoreController.serveTunFd(SOCKET_NAME, pfd)
            } finally {
                runCatching { pfd.close() }
            }
        } finally {
            runCatching { Os.close(bridgeFd) }
        }
        if (!sent) error(UiText.get(R.string.ui_l3_socks_ne_prinyal_kanal))
        if (!ready.await(READY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) error(UiText.get(R.string.ui_l3_socks_ne_otvetil))
        val opened = port
        if (opened <= 0) error(UiText.get(R.string.ui_l3_socks_ne_otkryl_port))
        val enginePfd = ParcelFileDescriptor.dup(engineFd)
        val started = try {
            WarpEngine.startMasqueSession(context, enginePfd.fd, callback)
        } finally {
            runCatching { enginePfd.close() }
        }
        if (started.isFailure) error(started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_masque_ne_zapustilsya))
        opened
    }.onFailure { stop() }

    private fun dnsServers(settings: AppSettings, v4Only: Boolean): List<String> {
        return if (MasqueSmartDns.usesVirtualDns(settings)) {
            if (v4Only) listOf("192.0.2.3") else listOf("192.0.2.3", "2001:db8:1111::3")
        } else {
            buildList {
                add("1.1.1.1")
                add("1.0.0.1")
                if (!v4Only) {
                    add("2606:4700:4700::1111")
                    add("2606:4700:4700::1001")
                }
            }
        }
    }

    fun stop() {
        runCatching { WarpEngine.stopMasque() }
        val proc: Process?
        val fd: FileDescriptor?
        synchronized(lock) {
            proc = process
            fd = socketFd
            process = null
            socketFd = null
            port = 0
        }
        if (fd != null) runCatching { Os.close(fd) }
        if (proc != null) {
            runCatching { proc.destroy() }
            if (!runCatching { proc.waitFor(500, TimeUnit.MILLISECONDS) }.getOrDefault(true)) {
                runCatching { proc.destroyForcibly() }
                runCatching { proc.waitFor(1000, TimeUnit.MILLISECONDS) }
            }
        }
    }
}
