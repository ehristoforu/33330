package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.xray.XrayLaunch
import dev.framecraft.app.xray.XrayRunner
import dev.framecraft.app.xray.XrayRuntime
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

object OpenVpnEngine {
    data class Session(
        val launch: XrayLaunch,
        val socksPort: Int,
        val username: String,
        val password: String,
        val obfs: Process?,
    )

    private val lock = Any()
    @Volatile
    private var current: Session? = null

    fun isAlive(): Boolean {
        val session = current ?: return false
        if (!session.launch.isAlive()) return false
        val obfs = session.obfs
        return obfs == null || obfs.isAlive
    }

    fun surfacePort(): Int = current?.takeIf { isAlive() }?.socksPort ?: 0

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun stopLocked() {
        val session = current
        current = null
        session ?: return
        runCatching { session.launch.close() }
        session.obfs?.let { stopProcess(it) }
    }

    fun start(context: Context, attempt: OpenVpnAttempt, onLog: (String) -> Unit = {}): Result<Session> = runCatching {
        stop()
        var obfs: Process? = null
        var launch: XrayLaunch? = null
        try {
            var profile = attempt.profile
            val remote = attempt.obfs
            if (remote != null) {
                val localPort = allocateUdpPort()
                obfs = startObfsProxy(context, localPort, remote, onLog)
                profile = profile.copy(server = "127.0.0.1", port = localPort, network = "udp")
            }
            val socksPort = XrayRuntime.allocatePort()
            val (username, password) = XrayRuntime.freshCredentials()
            val generated = OpenVpnConfigBuilder.build(profile, socksPort, username, password).getOrThrow()
            val started = XrayRunner.start(context, generated, emptyList(), onLog).getOrThrow()
            launch = started
            val ready = SocksProbe.waitReady(socksPort, username, password, 15_000L) { started.isAlive() }
            if (!ready) error(started.lastError.ifBlank { "ядро OpenVPN не запустилось" })
            if (!probeTunnel(socksPort, username, password, 9_000L, started)) {
                error(started.lastError.ifBlank { "OpenVPN не установил соединение" })
            }
            val session = Session(started, socksPort, username, password, obfs)
            synchronized(lock) { current = session }
            session
        } catch (t: Throwable) {
            runCatching { launch?.close() }
            obfs?.let { stopProcess(it) }
            throw t
        }
    }

    private fun allocateUdpPort(): Int = DatagramSocket(0).use { it.localPort }

    private fun startObfsProxy(context: Context, port: Int, remote: Obfs4Remote, onLog: (String) -> Unit): Process {
        val bin = WarpEngine.binary(context)
        if (!bin.isFile) error("модуль режимов не установлен")
        val dir = File(context.noBackupFilesDir, "modes").apply { mkdirs() }
        val cfg = File(dir, "obfs-${System.currentTimeMillis()}.json")
        val json = JSONObject()
            .put("listen", "127.0.0.1:$port")
            .put("remoteIp", remote.remoteIp)
            .put("remotePort", remote.remotePort.toString())
            .put("cert", remote.cert)
        cfg.writeText(json.toString(), Charsets.UTF_8)
        val proc = ProcessBuilder(bin.absolutePath, "-action", "obfs4-proxy", "-config", cfg.absolutePath)
            .redirectErrorStream(false)
            .start()
        val ok = AtomicBoolean(false)
        val ready = CountDownLatch(1)
        thread(name = "framecraft-obfs4-out", isDaemon = true) {
            runCatching {
                proc.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        if (runCatching { JSONObject(trimmed).optBoolean("ok", false) }.getOrDefault(false)) {
                            ok.set(true)
                            ready.countDown()
                        } else {
                            onLog(trimmed)
                        }
                    }
                }
            }
            ready.countDown()
        }
        thread(name = "framecraft-obfs4-err", isDaemon = true) {
            runCatching {
                proc.errorStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) onLog(line.trim())
                    }
                }
            }
        }
        if (!ready.await(20, TimeUnit.SECONDS) || !ok.get() || !proc.isAlive) {
            stopProcess(proc)
            runCatching { cfg.delete() }
            error("obfs4-прокси не запустился")
        }
        runCatching { cfg.delete() }
        return proc
    }

    private fun stopProcess(proc: Process) {
        runCatching {
            proc.destroy()
            if (!proc.waitFor(800, TimeUnit.MILLISECONDS)) proc.destroyForcibly()
        }
    }

    private fun probeTunnel(
        socksPort: Int,
        username: String,
        password: String,
        timeoutMs: Long,
        launch: XrayLaunch,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!launch.isAlive()) return false
            if (socksConnect(socksPort, username, password, "1.1.1.1", 80, 2500)) return true
            Thread.sleep(300)
        }
        return false
    }

    internal fun socksConnect(
        socksPort: Int,
        username: String,
        password: String,
        host: String,
        port: Int,
        timeoutMs: Int,
    ): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", socksPort), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream())
            out.write(byteArrayOf(5, 1, 2))
            out.flush()
            val greet = ByteArray(2)
            input.readFully(greet)
            if (greet[0].toInt() != 5 || greet[1].toInt() != 2) return@runCatching false
            val user = username.toByteArray(Charsets.UTF_8)
            val pass = password.toByteArray(Charsets.UTF_8)
            out.write(1)
            out.write(user.size)
            out.write(user)
            out.write(pass.size)
            out.write(pass)
            out.flush()
            val auth = ByteArray(2)
            input.readFully(auth)
            if (auth[0].toInt() != 1 || auth[1].toInt() != 0) return@runCatching false
            val address = InetAddress.getByName(host)
            val raw = address.address
            if (raw.size != 4) return@runCatching false
            out.write(byteArrayOf(5, 1, 0, 1))
            out.write(raw)
            out.write((port shr 8) and 0xff)
            out.write(port and 0xff)
            out.flush()
            val head = ByteArray(4)
            input.readFully(head)
            if (head[0].toInt() != 5 || head[1].toInt() != 0) return@runCatching false
            when (head[3].toInt()) {
                1 -> input.readFully(ByteArray(6))
                4 -> input.readFully(ByteArray(18))
                3 -> {
                    val length = input.read()
                    if (length < 0) return@runCatching false
                    input.readFully(ByteArray(length + 2))
                }
                else -> return@runCatching false
            }
            true
        }
    }.getOrDefault(false)
}
