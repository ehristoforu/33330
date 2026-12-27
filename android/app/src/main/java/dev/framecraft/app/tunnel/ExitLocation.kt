package dev.framecraft.app.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

object ExitLocation {
    private const val TRACE_SCHEME_HOST = "http://www.cloudflare.com"
    private const val TRACE_HOST = "www.cloudflare.com"
    private const val TRACE_PATH = "/cdn-cgi/trace"

    fun parseLoc(body: String): String = ProbePolicy.parseTrace(body).second

    fun lookupThroughVpn(context: Context, attempts: Int = 2, timeoutMs: Int = 4500, strict: Boolean = false): String? {
        repeat(attempts.coerceAtLeast(1)) {
            val network = vpnNetwork(context)
            if (network != null) {
                val viaNetwork = runCatching { fetchViaNetwork(network, timeoutMs) }.getOrNull()
                if (!viaNetwork.isNullOrBlank()) return viaNetwork
                val viaSocket = runCatching { fetchViaBoundSocket(network, timeoutMs) }.getOrNull()
                if (!viaSocket.isNullOrBlank()) return viaSocket
            }
            if (!strict) {
                val plain = runCatching { fetchPlain(timeoutMs) }.getOrNull()
                if (!plain.isNullOrBlank()) return plain
            }
            runCatching { Thread.sleep(350) }
        }
        return null
    }

    private fun vpnNetwork(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return runCatching {
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }.getOrNull()
    }

    private fun fetchViaNetwork(network: Network, timeoutMs: Int): String? {
        val conn = network.openConnection(URL("$TRACE_SCHEME_HOST$TRACE_PATH")) as? HttpURLConnection ?: return null
        return readTrace(conn, timeoutMs)
    }

    private fun fetchPlain(timeoutMs: Int): String? {
        val conn = URL("$TRACE_SCHEME_HOST$TRACE_PATH").openConnection() as? HttpURLConnection ?: return null
        return readTrace(conn, timeoutMs)
    }

    private fun readTrace(conn: HttpURLConnection, timeoutMs: Int): String? {
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "FrameCraft-ExitCheck")
        conn.setRequestProperty("Connection", "close")
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            parseLoc(body).ifBlank { null }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchViaBoundSocket(network: Network, timeoutMs: Int): String? {
        val addresses = InetAddress.getAllByName(TRACE_HOST)
        for (addr in addresses) {
            val loc = runCatching {
                Socket().use { socket ->
                    network.bindSocket(socket)
                    socket.soTimeout = timeoutMs
                    socket.connect(InetSocketAddress(addr, 80), timeoutMs)
                    val request = "GET $TRACE_PATH HTTP/1.1\r\nHost: $TRACE_HOST\r\nUser-Agent: FrameCraft-ExitCheck\r\nAccept: */*\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(request.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(2048)
                    while (out.size() < 8192) {
                        val n = socket.getInputStream().read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    val text = out.toString("UTF-8")
                    val body = text.substringAfter("\r\n\r\n", "")
                    parseLoc(body).ifBlank { parseLoc(text) }
                }
            }.getOrNull()
            if (!loc.isNullOrBlank()) return loc
        }
        return null
    }
}
