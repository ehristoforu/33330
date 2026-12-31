package dev.framecraft.app.connect

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

object PsiphonSocksFront {
    private const val SOCKS_VERSION = 5
    private const val CMD_CONNECT = 1
    private const val ATYP_IPV4 = 1
    private const val ATYP_DOMAIN = 3
    private const val ATYP_IPV6 = 4
    private const val METHOD_NO_AUTH = 0
    private const val METHOD_NONE_ACCEPTABLE = 0xFF
    private const val REP_SUCCESS = 0
    private const val REP_GENERAL_FAILURE = 1
    private const val REP_CMD_NOT_SUPPORTED = 7
    private const val UPSTREAM_TIMEOUT_MS = 15_000
    private const val BACKLOG = 128
    private const val LOOPBACK = "127.0.0.1"

    @Volatile
    private var running = false
    private var server: ServerSocket? = null
    private var upstreamPort = 0
    private val rejected = AtomicLong(0)

    fun start(psiphonSocksPort: Int): Int {
        stop()
        upstreamPort = psiphonSocksPort
        rejected.set(0)
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), BACKLOG)
            }
        } catch (e: Exception) {
            return -1
        }
        server = socket
        running = true
        Thread({ acceptLoop(socket) }, "psiphon-socks-front").apply { isDaemon = true }.start()
        return socket.localPort
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }

    fun rejectedCount(): Long = rejected.get()

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                null
            } ?: break
            Thread({ handle(client) }, "psiphon-socks-front-flow").apply { isDaemon = true }.start()
        }
    }

    private fun handle(client: Socket) {
        try {
            client.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(client.getInputStream()))
            val output = BufferedOutputStream(client.getOutputStream())
            if (!negotiate(input, output)) {
                closeQuietly(client)
                return
            }
            val header = ByteArray(4).also { input.readFully(it) }
            if ((header[0].toInt() and 0xFF) != SOCKS_VERSION) {
                closeQuietly(client)
                return
            }
            val command = header[1].toInt() and 0xFF
            val addressBlock = readAddressBlock(input, header[3].toInt() and 0xFF)
            if (addressBlock == null) {
                reply(output, REP_GENERAL_FAILURE)
                closeQuietly(client)
                return
            }
            if (command != CMD_CONNECT) {
                rejected.incrementAndGet()
                reply(output, REP_CMD_NOT_SUPPORTED)
                closeQuietly(client)
                return
            }
            relay(client, input, output, header, addressBlock)
        } catch (_: Throwable) {
            closeQuietly(client)
        }
    }

    private fun negotiate(input: DataInputStream, output: OutputStream): Boolean {
        if (input.read() != SOCKS_VERSION) return false
        val count = input.read()
        if (count <= 0) return false
        val methods = ByteArray(count).also { input.readFully(it) }
        if (methods.none { (it.toInt() and 0xFF) == METHOD_NO_AUTH }) {
            output.write(byteArrayOf(SOCKS_VERSION.toByte(), METHOD_NONE_ACCEPTABLE.toByte()))
            output.flush()
            return false
        }
        output.write(byteArrayOf(SOCKS_VERSION.toByte(), METHOD_NO_AUTH.toByte()))
        output.flush()
        return true
    }

    private fun readAddressBlock(input: DataInputStream, addressType: Int): ByteArray? = try {
        when (addressType) {
            ATYP_IPV4 -> ByteArray(4 + 2).also { input.readFully(it) }
            ATYP_IPV6 -> ByteArray(16 + 2).also { input.readFully(it) }
            ATYP_DOMAIN -> {
                val length = input.read()
                if (length <= 0) {
                    null
                } else {
                    ByteArray(1 + length + 2).also {
                        it[0] = length.toByte()
                        input.readFully(it, 1, length + 2)
                    }
                }
            }
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    private fun reply(output: OutputStream, code: Int) {
        runCatching {
            output.write(byteArrayOf(SOCKS_VERSION.toByte(), code.toByte(), 0, ATYP_IPV4.toByte(), 0, 0, 0, 0, 0, 0))
            output.flush()
        }
    }

    private fun relay(
        client: Socket,
        clientIn: DataInputStream,
        clientOut: OutputStream,
        header: ByteArray,
        addressBlock: ByteArray,
    ) {
        val upstream = try {
            Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(InetAddress.getByName(LOOPBACK), upstreamPort), UPSTREAM_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            reply(clientOut, REP_GENERAL_FAILURE)
            closeQuietly(client)
            return
        }
        try {
            val upIn = DataInputStream(BufferedInputStream(upstream.getInputStream()))
            val upOut = BufferedOutputStream(upstream.getOutputStream())
            upOut.write(byteArrayOf(SOCKS_VERSION.toByte(), 1, METHOD_NO_AUTH.toByte()))
            upOut.flush()
            if (upIn.read() != SOCKS_VERSION || upIn.read() != METHOD_NO_AUTH) {
                reply(clientOut, REP_GENERAL_FAILURE)
                closeQuietly(upstream)
                closeQuietly(client)
                return
            }
            upOut.write(header)
            upOut.write(addressBlock)
            upOut.flush()
            val replyHeader = ByteArray(4).also { upIn.readFully(it) }
            val replyBlock = readAddressBlock(upIn, replyHeader[3].toInt() and 0xFF)
            clientOut.write(replyHeader)
            if (replyBlock != null) clientOut.write(replyBlock)
            clientOut.flush()
            if ((replyHeader[1].toInt() and 0xFF) != REP_SUCCESS) {
                closeQuietly(upstream)
                closeQuietly(client)
                return
            }
            Thread({ pump(upIn, clientOut, client, upstream) }, "psiphon-socks-front-down").apply {
                isDaemon = true
            }.start()
            pump(clientIn, upOut, upstream, client)
        } catch (_: Throwable) {
            closeQuietly(upstream)
            closeQuietly(client)
        }
    }

    private fun pump(input: InputStream, output: OutputStream, first: Socket, second: Socket) {
        try {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: Throwable) {
            closeQuietly(first)
            closeQuietly(second)
        } finally {
            closeQuietly(first)
            closeQuietly(second)
        }
    }

    private fun closeQuietly(socket: Socket?) {
        runCatching { socket?.close() }
    }
}
