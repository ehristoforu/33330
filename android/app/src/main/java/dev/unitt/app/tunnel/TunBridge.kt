package dev.unitt.app.tunnel

import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/** Pumps raw IPv4 packets between the Android TUN fd and the Go core. */
class TunBridge(
    private val pfd: ParcelFileDescriptor,
    private val port: Int,
) {
    @Volatile private var running = true
    private var socket: DatagramSocket? = null

    fun start() {
        val resources = runCatching {
            Triple(
                FileInputStream(pfd.fileDescriptor),
                FileOutputStream(pfd.fileDescriptor),
                DatagramSocket(),
            )
        }.getOrElse {
            CoreController.log("[ERR] tun: ${it.message ?: it.javaClass.simpleName}")
            running = false
            return
        }
        val input = resources.first
        val output = resources.second
        val sock = resources.third
        socket = sock
        val target = runCatching { InetAddress.getByName("127.0.0.1") }.getOrElse {
            CoreController.log("[ERR] tun target: ${it.message ?: it.javaClass.simpleName}")
            running = false
            runCatching { sock.close() }
            return
        }

        thread(name = "unitt-tun-up", isDaemon = true) {
            val buf = ByteArray(32768)
            try {
                while (running) {
                    val n = input.read(buf)
                    if (n <= 0) continue
                    sock.send(DatagramPacket(buf, n, target, port))
                }
            } catch (_: Exception) {
            }
        }
        thread(name = "unitt-tun-down", isDaemon = true) {
            val buf = ByteArray(32768)
            try {
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    output.write(buf, 0, p.length)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        runCatching { pfd.close() }
    }
}
