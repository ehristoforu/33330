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
        val path = File(File(context.applicationContext.filesDir, "lantern-radiance"), "data")
            .let { File(it, SOCKET_NAME) }
        val staleSocket: LocalSocket?
        val staleThread: Thread?
        synchronized(lock) {
            if (thread?.isAlive == true && socket != null) return true
            staleSocket = socket
            staleThread = thread
            socket = null
            thread = null
        }
        runCatching { staleSocket?.close() }
        if (staleThread != null && staleThread !== Thread.currentThread()) {
            runCatching { staleThread.join(800L) }
        }
        val local = connectWithRetry(path, 10_000L)
        if (local == null) {
            error = "sidecar did not expose its TUN handoff socket"
            CoreController.log("[$TAG] $error")
            return false
        }
        val worker = Thread({ serve(local, establishTun) }, "lantern-tun-handoff").apply { isDaemon = true }
        synchronized(lock) {
            socket = local
            thread = worker
        }
        worker.start()
        return true
    }

    private fun serve(local: LocalSocket, establishTun: (LanternTunRequest) -> ParcelFileDescriptor) {
        try {
            CoreController.log("[$TAG] handoff connected — waiting for engine TUN requests")
            val reader = BufferedReader(InputStreamReader(local.inputStream))
            while (true) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("OPEN ")) continue
                val reply = try {
                    val request = LanternTunRequest.parse(line.removePrefix("OPEN "))
                    CoreController.log(
                        "[$TAG] engine requested TUN (mtu=${request.mtu}, v4=${request.inet4.joinToString(",")}" +
                            ", v6=${request.inet6.joinToString(",")})",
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
        } catch (t: Throwable) {
            CoreController.log("[$TAG] handoff ended: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            runCatching { local.close() }
            synchronized(lock) {
                if (socket === local) {
                    socket = null
                    thread = null
                }
            }
        }
    }

    fun close() {
        val currentSocket: LocalSocket?
        val currentThread: Thread?
        synchronized(lock) {
            currentSocket = socket
            currentThread = thread
            socket = null
            thread = null
        }
        runCatching { currentSocket?.close() }
        if (currentThread != null && currentThread !== Thread.currentThread()) {
            runCatching { currentThread.join(800L) }
        }
    }

    private fun connectWithRetry(path: File, timeoutMs: Long): LocalSocket? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val local = LocalSocket()
            try {
                local.connect(LocalSocketAddress(path.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                return local
            } catch (t: Throwable) {
                runCatching { local.close() }
                runCatching { Thread.sleep(200L) }
            }
        }
        return null
    }
}
