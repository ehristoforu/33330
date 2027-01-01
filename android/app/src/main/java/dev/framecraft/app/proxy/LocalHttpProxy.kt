package dev.framecraft.app.proxy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import kotlin.concurrent.thread

object LocalHttpProxy {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    @Volatile var port: Int = 0
        private set
    @Volatile private var socksPort: Int = 0
    @Volatile private var socksUser: String = ""
    @Volatile private var socksPass: String = ""
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())

    fun isRunning(): Boolean = running && server?.isClosed == false

    fun start(listenPort: Int, upstreamSocksPort: Int, username: String, password: String, onLog: (String) -> Unit = {}): Boolean {
        stop()
        if (listenPort !in 1024..65535 || upstreamSocksPort !in 1..65535) {
            onLog(UiText.get(R.string.ui_http_shlyuz_nevernyy_port))
            return false
        }
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort))
            }
        }.getOrElse { error ->
            onLog(UiText.get(R.string.ui_http_shlyuz_127_0_0_1_ne_zapuschen, listenPort, error.message ?: error.javaClass.simpleName))
            return false
        }
        server = socket
        running = true
        port = listenPort
        socksPort = upstreamSocksPort
        socksUser = username
        socksPass = password
        thread(name = "framecraft-http-proxy", isDaemon = true) {
            while (running) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                sockets.add(client)
                thread(name = "framecraft-http-proxy-client", isDaemon = true) {
                    handleClient(client)
                }
            }
        }
        return true
    }

    fun stop() {
        running = false
        val active = server
        server = null
        port = 0
        runCatching { active?.close() }
        val snapshot = synchronized(sockets) {
            val copy = sockets.toList()
            sockets.clear()
            copy
        }
        snapshot.forEach { runCatching { it.close() } }
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 15_000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val requestLine = readLine(input) ?: return
            val headers = mutableListOf<String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                headers.add(line)
                if (headers.size > 100) break
            }
            val parts = requestLine.split(' ', limit = 3)
            if (parts.size < 3) {
                writeError(output, 400, "Bad Request")
                return
            }
            val method = parts[0].uppercase(Locale.US)
            val target = parts[1]
            if (method == "CONNECT") {
                val hostPort = parseHostPort(target, 443)
                if (hostPort == null) {
                    writeError(output, 400, "Bad Request")
                    return
                }
                upstream = connectViaSocks(hostPort.first, hostPort.second)
                sockets.add(upstream)
                output.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: FrameCraft\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                output.flush()
                relay(client, upstream, input)
                return
            }
            if (!target.startsWith("http://", ignoreCase = true)) {
                writeError(output, 400, "Only HTTP and CONNECT are supported")
                return
            }
            val uri = runCatching { URI(target) }.getOrNull()
            val host = uri?.host
            if (uri == null || host.isNullOrBlank()) {
                writeError(output, 400, "Bad Request")
                return
            }
            val serverPort = if (uri.port in 1..65535) uri.port else 80
            upstream = connectViaSocks(host, serverPort)
            sockets.add(upstream)
            val path = (uri.rawPath.takeIf { !it.isNullOrEmpty() } ?: "/") + (uri.rawQuery?.let { "?$it" }.orEmpty())
            val head = buildString {
                append(method).append(' ').append(path).append(' ').append(parts[2]).append("\r\n")
                for (line in headers) {
                    val name = line.substringBefore(':', "").trim().lowercase()
                    if (name in setOf("proxy-connection", "proxy-authorization", "connection", "keep-alive")) continue
                    append(line).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            upstream.getOutputStream().write(head.toByteArray(StandardCharsets.ISO_8859_1))
            upstream.getOutputStream().flush()
            relay(client, upstream, input)
        } catch (_: Exception) {
            runCatching {
                client.getOutputStream().write(
                    "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .toByteArray(StandardCharsets.ISO_8859_1),
                )
                client.getOutputStream().flush()
            }
        } finally {
            upstream?.let { sockets.remove(it); runCatching { it.close() } }
            sockets.remove(client)
            runCatching { client.close() }
        }
    }

    private fun relay(client: Socket, upstream: Socket, clientInput: InputStream) {
        client.soTimeout = 0
        upstream.soTimeout = 0
        val toUpstream = thread(name = "framecraft-http-proxy-up", isDaemon = true) {
            copyAndShutdown(clientInput, upstream)
        }
        val toClient = thread(name = "framecraft-http-proxy-down", isDaemon = true) {
            copyAndShutdown(upstream.getInputStream(), client)
        }
        toUpstream.join()
        toClient.join()
    }

    private fun copyAndShutdown(input: InputStream, outputSocket: Socket) {
        runCatching { input.copyTo(outputSocket.getOutputStream()) }
        runCatching { outputSocket.shutdownOutput() }
    }

    private fun connectViaSocks(host: String, port: Int): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress("127.0.0.1", socksPort), 5_000)
        sockets.add(socket)
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val user = socksUser
        val pass = socksPass
        val useAuth = user.isNotEmpty() || pass.isNotEmpty()
        if (useAuth) {
            output.write(byteArrayOf(5, 1, 2))
        } else {
            output.write(byteArrayOf(5, 1, 0))
        }
        output.flush()
        val greet = ByteArray(2)
        readFully(input, greet)
        if (greet[0].toInt() != 5) throw IOException("SOCKS5 handshake failed")
        if (greet[1].toInt() == 2) {
            val u = user.toByteArray(StandardCharsets.UTF_8)
            val p = pass.toByteArray(StandardCharsets.UTF_8)
            val auth = ByteArrayOutputStream()
            auth.write(1)
            auth.write(u.size)
            auth.write(u)
            auth.write(p.size)
            auth.write(p)
            output.write(auth.toByteArray())
            output.flush()
            val reply = ByteArray(2)
            readFully(input, reply)
            if (reply[1].toInt() != 0) throw IOException("SOCKS5 auth failed")
        } else if (greet[1].toInt() != 0) {
            throw IOException("SOCKS5 method rejected")
        }
        val request = ByteArrayOutputStream()
        request.write(5)
        request.write(1)
        request.write(0)
        val literal = runCatching { InetAddress.getByName(host) }.getOrNull()
        if (literal != null && !host.contains(':') && host.matches(Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$"))) {
            request.write(1)
            request.write(literal.address)
        } else {
            val name = host.toByteArray(StandardCharsets.UTF_8)
            require(name.size <= 255) { "Host too long" }
            request.write(3)
            request.write(name.size)
            request.write(name)
        }
        request.write((port ushr 8) and 0xff)
        request.write(port and 0xff)
        output.write(request.toByteArray())
        output.flush()
        val head = ByteArray(4)
        readFully(input, head)
        if (head[0].toInt() != 5 || head[1].toInt() != 0) throw IOException("SOCKS5 connect failed")
        val skip = when (head[3].toInt()) {
            1 -> 4
            4 -> 16
            3 -> {
                val len = input.read()
                if (len < 0) throw IOException("SOCKS5 truncated reply")
                len
            }
            else -> throw IOException("SOCKS5 bad address type")
        }
        val discard = ByteArray(skip + 2)
        readFully(input, discard)
        socket.soTimeout = 0
        return socket
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) throw IOException("Unexpected end of stream")
            offset += count
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(StandardCharsets.ISO_8859_1)
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                out.write(b)
                if (out.size() > 8192) throw IOException("Header line too long")
            }
        }
        return out.toString(StandardCharsets.ISO_8859_1)
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int>? {
        val value = authority.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end <= 1) return null
            val host = value.substring(1, end)
            val port = value.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return if (port in 1..65535) host to port else null
        }
        val colon = value.lastIndexOf(':')
        if (colon > 0 && value.indexOf(':') == colon) {
            val port = value.substring(colon + 1).toIntOrNull() ?: return null
            return if (port in 1..65535) value.substring(0, colon) to port else null
        }
        return value to defaultPort
    }

    private fun writeError(output: java.io.OutputStream, code: Int, message: String) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val head = "HTTP/1.1 $code $message\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        output.write(head.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }
}
