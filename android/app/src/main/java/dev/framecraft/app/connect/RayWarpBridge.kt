package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.os.ParcelFileDescriptor
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.xray.RayConfig
import java.io.File
import java.io.FileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object RayWarpBridge {
    private const val L3_SOCKET = "framecraft_ray_l3"
    private const val AWG_SOCKET = "framecraft_ray_awg"
    private const val READY_TIMEOUT_MS = 15_000L
    private const val MTU = "1280"

    private val lock = Any()
    @Volatile private var l3Process: Process? = null
    @Volatile private var engineFd: FileDescriptor? = null
    @Volatile private var activeMode = ""
    @Volatile private var socksPort = 0

    fun isRunning(): Boolean = socksPort > 0 && l3Process?.isAlive == true

    fun start(
        context: Context,
        settings: AppSettings,
        masqueCallback: MasqueServiceCallback?,
    ): Result<Int> = runCatching {
        stop()
        val transport = RayConfig.normalizeWarpTransport(settings.rayWarpTransport)
        when (transport) {
            RayConfig.WARP_AWG -> startAwg(context, settings)
            RayConfig.WARP_AUTO -> {
                val masque = runCatching { startMasque(context, settings, masqueCallback) }
                if (masque.isSuccess) {
                    masque.getOrThrow()
                } else {
                    stop()
                    CoreController.log(UiText.get(R.string.ui_ray_warp_masque_nedostupen_pereklyuchenie_na_awg))
                    startAwg(context, settings)
                }
            }
            else -> startMasque(context, settings, masqueCallback)
        }
    }.onFailure { stop() }

    private fun startMasque(
        context: Context,
        settings: AppSettings,
        callback: MasqueServiceCallback?,
    ): Int {
        if (callback == null) error(UiText.get(R.string.ui_warp_masque_nedostupen_vne_servisa))
        if (!MasqueNativeEngine.ensureLoaded()) error(UiText.get(R.string.ui_biblioteka_masque_ne_zagruzhena))
        val identity = WarpEngine.startMasque(context, android.os.Build.MODEL ?: "Android").getOrThrow()
        val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(identity) }.getOrNull().orEmpty()
        val (v4Raw, v6Raw) = WarpEngine.extractIdentityAddress(inspected.ifBlank { identity })
        val v4Only = settings.warpIpv4Only || v6Raw.isNullOrBlank()
        val v6 = if (v4Only) "" else v6Raw.orEmpty()
        val dns = if (v4Only) listOf("1.1.1.1", "1.0.0.1") else listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
        val l3 = startL3(context, v4Raw.ifBlank { "172.16.0.2" }, v6, dns)
        val fds = socketPair()
        val engine = fds.first
        try {
            if (!serve(L3_SOCKET, fds.second)) error(UiText.get(R.string.ui_l3_socks_ne_prinyal_kanal))
        } finally {
            runCatching { Os.close(fds.second) }
        }
        val port = awaitReady(l3)
        synchronized(lock) {
            engineFd = engine
            activeMode = RayConfig.WARP_MASQUE
            socksPort = port
        }
        val enginePfd = ParcelFileDescriptor.dup(engine)
        val started = try {
            WarpEngine.startMasqueSession(context, enginePfd.fd, callback)
        } finally {
            runCatching { enginePfd.close() }
        }
        if (started.isFailure) error(started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_masque_ne_zapustilsya))
        return port
    }

    private fun startAwg(context: Context, settings: AppSettings): Int {
        val custom = ModeSecrets.loadAwgConfig(context)
        val identity = ModeSecrets.loadWarpIdentity(context)?.takeIf { it.isValid() }
            ?: if (custom != null) {
                WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
            } else {
                val enrolled = WarpEngine.enroll(context, android.os.Build.MODEL ?: "Android").getOrThrow()
                ModeSecrets.saveWarpIdentity(context, enrolled)
                enrolled
            }
        val payload = DirectModeConfigBuilder.build(
            identity,
            custom,
            settings,
            BaseModeCatalog.AUTOWARP,
            WarpEndpoints.load(context),
            ModeSecrets.loadWarpScanProfile(context),
        )
        val v4 = payload.optString("addressV4", "172.16.0.2").substringBefore('/').ifBlank { "172.16.0.2" }
        val v6 = if (settings.warpIpv4Only) "" else payload.optString("addressV6").substringBefore('/').trim()
        val dns = if (v6.isBlank()) listOf("1.1.1.1", "1.0.0.1") else listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111")
        val l3 = startL3(context, v4, v6, dns)
        val fds = socketPair()
        val engine = fds.first
        try {
            val started = WarpEngine.startDirect(context, payload.toString(), "@$AWG_SOCKET") { line ->
                if (line.startsWith("HANDSHAKE|") || line.startsWith("OK|") || line.startsWith("PHASE|")) {
                    CoreController.log("[ray-warp] $line")
                }
            }
            if (started.isFailure) error(started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_awg_ne_zapustilsya))
            if (!serve(L3_SOCKET, fds.second)) error(UiText.get(R.string.ui_l3_socks_ne_prinyal_kanal))
            if (!serve(AWG_SOCKET, engine)) {
                CoreController.log(UiText.get(R.string.ui_ray_warp_awg_ne_prinyal_kanal))
            }
        } finally {
            runCatching { Os.close(fds.second) }
            runCatching { Os.close(engine) }
        }
        val port = awaitReady(l3)
        synchronized(lock) {
            engineFd = null
            activeMode = RayConfig.WARP_AWG
            socksPort = port
        }
        return port
    }

    private fun startL3(context: Context, v4: String, v6: String, dns: List<String>): Process {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libframecraft_base.so")
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_l3_socks_ne_ustanovlen))
        val command = ArrayList<String>()
        command += bin.absolutePath
        command += listOf("l3-socks", "-tun-sock", L3_SOCKET, "-listen", "127.0.0.1:0", "-ipv4", v4, "-mtu", MTU, "-dns", dns.joinToString(","))
        if (v6.isNotBlank()) command += listOf("-ipv6", v6)
        val proc = ProcessBuilder(command).redirectErrorStream(true).start()
        synchronized(lock) { l3Process = proc }
        return proc
    }

    private fun awaitReady(proc: Process): Int {
        val ready = CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicInteger(0)
        thread(name = "framecraft-ray-warp-log", isDaemon = true) {
            try {
                proc.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("READY|port=")) {
                            val bound = line.substringAfter("port=").trim().toIntOrNull() ?: 0
                            if (bound > 0) {
                                result.set(bound)
                                ready.countDown()
                            }
                        } else if (line.isNotBlank()) {
                            CoreController.log("[ray-warp] $line")
                        }
                    }
                }
            } catch (t: Throwable) {
                CoreController.log(UiText.get(R.string.ui_ray_warp_log, t.message ?: t.javaClass.simpleName))
            } finally {
                ready.countDown()
            }
        }
        if (!ready.await(READY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) error(UiText.get(R.string.ui_l3_socks_ne_otvetil))
        val port = result.get()
        if (port <= 0) error(UiText.get(R.string.ui_l3_socks_ne_otkryl_port))
        CoreController.log("[ray-warp] L3-SOCKS 127.0.0.1:$port")
        return port
    }

    private fun socketPair(): Pair<FileDescriptor, FileDescriptor> {
        val fds = arrayOf(FileDescriptor(), FileDescriptor())
        Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_DGRAM, 0, fds[0], fds[1])
        listOf(fds[0], fds[1]).forEach { fd ->
            runCatching { Os.fcntlInt(fd, OsConstants.F_SETFD, OsConstants.FD_CLOEXEC) }
                .onFailure { CoreController.log("[ray-warp] cloexec: ${it.message ?: it.javaClass.simpleName}") }
        }
        return fds[0] to fds[1]
    }

    private fun serve(name: String, fd: FileDescriptor): Boolean {
        val pfd = ParcelFileDescriptor.dup(fd)
        return try {
            CoreController.serveTunFd(name, pfd)
        } finally {
            runCatching { pfd.close() }
        }
    }

    fun stop() {
        val mode: String
        val proc: Process?
        val fd: FileDescriptor?
        synchronized(lock) {
            mode = activeMode
            proc = l3Process
            fd = engineFd
            activeMode = ""
            l3Process = null
            engineFd = null
            socksPort = 0
        }
        when (mode) {
            RayConfig.WARP_MASQUE -> runCatching { WarpEngine.stopMasque() }
            RayConfig.WARP_AWG -> runCatching { WarpEngine.stop() }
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
