package dev.framecraft.app.connect

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import dev.framecraft.app.tunnel.CoreController
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

internal object LanternTunHandoff {
    private const val SOCKET_NAME = "tun-handoff.sock"
    private const val TAG = "lantern"
    private val lock = Any()
    @Volatile private var thread: Thread? = null
    @Volatile private var socket: LocalSocket? = null
    @Volatile private var error: String = ""

    fun errorText(): String = error

    fun start(context: Context, establishTun: (LanternTunRequest) -> ParcelFileDescriptor): Boolean {
        synchronized(lock) {
            if (thread?.isAlive == true) return true
            val root = File(context.applicationContext.filesDir, "lantern-radiance")
            val path = File(File(root, "data"), SOCKET_NAME)
            if (!awaitSocket(path, 10_000L)) {
                error = "sidecar did not expose its TUN handoff socket"
                CoreController.log("[$TAG] $error")
                return false
            }
            val worker = Thread({
                try {
                    LocalSocket().use { local ->
                        local.connect(LocalSocketAddress(path.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                        socket = local
                        CoreController.log("[$TAG] handoff connected — waiting for engine TUN requests")
                        val reader = BufferedReader(InputStreamReader(local.inputStream))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (!line.startsWith("OPEN ")) continue
                            val reply = try {
                                val request = LanternTunRequest.parse(line.removePrefix("OPEN "))
                                CoreController.log(
                                    "[$TAG] engine requested TUN (mtu=${request.mtu}, v4=${request.inet4.joinToString(",")})",
                                )
                                val pfd = establishTun(request)
                                local.setFileDescriptorsForSend(arrayOf(pfd.fileDescriptor))
                                "OK ${pfd.fd}"
                            } catch (t: Throwable) {
                                error = "TUN establish failed: ${t.message ?: t.javaClass.simpleName}"
                                CoreController.log("[$TAG] $error")
                                "ERR ${t.message ?: t.javaClass.simpleName}".replace('\n', ' ')
                            }
                            local.outputStream.write((reply + "\n").toByteArray(Charsets.UTF_8))
                            local.outputStream.flush()
                        }
                    }
                } catch (t: Throwable) {
                    CoreController.log("[$TAG] handoff ended: ${t.message ?: t.javaClass.simpleName}")
                } finally {
                    socket = null
                    thread = null
                }
            }, "lantern-tun-handoff").apply { isDaemon = true }
            thread = worker
            worker.start()
        }
        return true
    }

    fun close() {
        runCatching { socket?.close() }
        val worker = thread
        thread = null
        if (worker != null && worker !== Thread.currentThread()) runCatching { worker.join(800L) }
    }

    private fun awaitSocket(path: File, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (path.exists()) return true
            Thread.sleep(200L)
        }
        return path.exists()
    }
}
