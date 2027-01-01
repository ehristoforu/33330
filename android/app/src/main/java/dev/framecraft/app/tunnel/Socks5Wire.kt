package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

internal data class HttpResult(val code: Int, val body: ByteArray)

internal object Socks5Wire {
    private const val VER = 0x05
    private const val NO_AUTH = 0x00
    private const val USER_PASS = 0x02
    private const val NO_METHOD = 0xff
    private const val CMD_CONNECT = 0x01
    private const val ATYP_IPV4 = 0x01
    private const val ATYP_DOMAIN = 0x03
    private const val ATYP_IPV6 = 0x04

    fun request(
        socksPort: Int,
        user: String,
        pass: String,
        url: String,
        maxBody: Int = 1 shl 20,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 12_000,
        totalTimeoutMs: Long = 15_000,
    ): HttpResult {
        val uri = URI(url)
        val scheme = uri.scheme.lowercase()
        val host = uri.host ?: throw IOException(UiText.get(R.string.ui_nekorrektnyy_url))
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        val path = buildString {
            append(uri.rawPath?.takeIf { it.isNotBlank() } ?: "/")
            uri.rawQuery?.let { append('?').append(it) }
        }
        val hostHeader = if ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) host else "$host:$port"
        val raw = openSocks(socksPort, user, pass, host, port, connectTimeoutMs, readTimeoutMs)
        var socket: Socket = raw
        try {
            if (scheme == "https") {
                val tls = SSLContext.getDefault().socketFactory
                    .createSocket(raw, host, port, true) as SSLSocket
                tls.soTimeout = readTimeoutMs
                val params = tls.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                tls.sslParameters = params
                tls.startHandshake()
                socket = tls
            }
            val out = socket.getOutputStream()
            val req = "GET $path HTTP/1.1\r\n" +
                "Host: $hostHeader\r\n" +
                "User-Agent: FrameCraft-Probe\r\n" +
                "Accept: */*\r\n" +
                "Connection: close\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()
            val input = BufferedInputStream(socket.getInputStream())
            val status = readLine(input) ?: throw IOException(UiText.get(R.string.ui_http_pustoy_otvet))
            val code = status.split(' ').getOrNull(1)?.toIntOrNull()
                ?: throw IOException(UiText.get(R.string.ui_http_nekorrektnyy_otvet))
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }
            val deadline = System.currentTimeMillis() + totalTimeoutMs
            val body = when {
                headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                    readChunked(input, maxBody, deadline)
                headers["content-length"] != null -> {
                    val len = headers["content-length"]!!.toLongOrNull() ?: 0L
                    readLimited(input, minOf(len, maxBody.toLong()).toInt(), deadline)
                }
                else -> readLimited(input, maxBody, deadline)
            }
            return HttpResult(code, body)
        } catch (e: Throwable) {
            if (e is IOException) throw e
            throw IOException(e.message ?: e.javaClass.simpleName, e)
        } finally {
            runCatching { socket.close() }
            if (socket !== raw) runCatching { raw.close() }
        }
    }

    private fun openSocks(
        socksPort: Int,
        user: String,
        pass: String,
        targetHost: String,
        targetPort: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Socket {
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress("127.0.0.1", socksPort), connectTimeoutMs)
            raw.soTimeout = readTimeoutMs
            val out = raw.getOutputStream()
            val inp = raw.getInputStream()
            val hasCreds = user.isNotEmpty() || pass.isNotEmpty()
            val greeting = if (hasCreds) byteArrayOf(VER.toByte(), 0x02, NO_AUTH.toByte(), USER_PASS.toByte())
            else byteArrayOf(VER.toByte(), 0x01, NO_AUTH.toByte())
            out.write(greeting)
            out.flush()
            val sel = readExact(inp, 2)
            if ((sel[0].toInt() and 0xff) != VER) throw IOException(UiText.get(R.string.ui_socks5_nevernyy_otvet_servera))
            when (sel[1].toInt() and 0xff) {
                NO_AUTH -> Unit
                USER_PASS -> {
                    val ub = user.toByteArray(Charsets.UTF_8)
                    val pb = pass.toByteArray(Charsets.UTF_8)
                    if (ub.isEmpty() || ub.size > 255 || pb.isEmpty() || pb.size > 255) {
                        throw IOException(UiText.get(R.string.ui_socks5_trebuetsya_avtorizatsiya))
                    }
                    val auth = ByteArray(3 + ub.size + pb.size)
                    auth[0] = 0x01
                    auth[1] = ub.size.toByte()
                    System.arraycopy(ub, 0, auth, 2, ub.size)
                    auth[2 + ub.size] = pb.size.toByte()
                    System.arraycopy(pb, 0, auth, 3 + ub.size, pb.size)
                    out.write(auth)
                    out.flush()
                    val ar = readExact(inp, 2)
                    if ((ar[0].toInt() and 0xff) != 0x01 || (ar[1].toInt() and 0xff) != 0x00) {
                        throw IOException(UiText.get(R.string.ui_socks5_avtorizatsiya_otklonena))
                    }
                }
                NO_METHOD -> throw IOException(UiText.get(R.string.ui_socks5_net_podhodyaschego_metoda_avtorizatsii))
                else -> throw IOException(UiText.get(R.string.ui_socks5_nepodderzhivaemyy_metod_avtorizatsii))
            }
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.isEmpty() || hostBytes.size > 255) throw IOException(UiText.get(R.string.ui_socks5_nekorrektnyy_adres))
            val req = ByteArray(7 + hostBytes.size)
            req[0] = VER.toByte()
            req[1] = CMD_CONNECT.toByte()
            req[2] = 0x00
            req[3] = ATYP_DOMAIN.toByte()
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort shr 8) and 0xff).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xff).toByte()
            out.write(req)
            out.flush()
            val head = readExact(inp, 4)
            if ((head[0].toInt() and 0xff) != VER) throw IOException(UiText.get(R.string.ui_socks5_nevernyy_otvet_connect))
            val rep = head[1].toInt() and 0xff
            if (rep != 0x00) throw IOException("SOCKS5: ${replyText(rep)}")
            when (head[3].toInt() and 0xff) {
                ATYP_IPV4 -> readExact(inp, 4 + 2)
                ATYP_IPV6 -> readExact(inp, 16 + 2)
                ATYP_DOMAIN -> {
                    val len = readExact(inp, 1)[0].toInt() and 0xff
                    readExact(inp, len + 2)
                }
                else -> throw IOException(UiText.get(R.string.ui_socks5_neizvestnyy_tip_adresa))
            }
            return raw
        } catch (e: Throwable) {
            runCatching { raw.close() }
            if (e is IOException) throw e
            throw IOException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    private fun replyText(rep: Int): String = when (rep) {
        1 -> UiText.get(R.string.ui_obschaya_oshibka_servera)
        2 -> UiText.get(R.string.ui_soedinenie_otkloneno)
        3 -> UiText.get(R.string.ui_set_ne_rabotaet)
        4 -> UiText.get(R.string.ui_host_ne_otvechaet)
        5 -> UiText.get(R.string.ui_soedinenie_otkloneno)
        6 -> UiText.get(R.string.ui_isteklo_vremya_ozhidaniya)
        7 -> UiText.get(R.string.ui_komanda_ne_podderzhivaetsya)
        8 -> UiText.get(R.string.ui_tip_adresa_ne_podderzhivaetsya)
        else -> UiText.get(R.string.ui_oshibka_connect, rep)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(buf, off, count - off)
            if (n <= 0) throw IOException(UiText.get(R.string.ui_socks5_soedinenie_zakryto))
            off += n
        }
        return buf
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < 8192) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.ISO_8859_1)
            }
            out.write(b)
        }
        throw IOException(UiText.get(R.string.ui_http_slishkom_dlinnaya_stroka))
    }

    private fun readLimited(input: InputStream, limit: Int, deadline: Long): ByteArray {
        if (limit <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(limit, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var remaining = limit
        while (remaining > 0) {
            if (System.currentTimeMillis() > deadline) break
            val want = minOf(remaining, buf.size)
            val n = input.read(buf, 0, want)
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readChunked(input: InputStream, maxBody: Int, deadline: Long): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBody, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        while (out.size() < maxBody) {
            if (System.currentTimeMillis() > deadline) break
            val sizeLine = readLine(input) ?: break
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size <= 0) break
            var remaining = size
            while (remaining > 0 && out.size() < maxBody) {
                if (System.currentTimeMillis() > deadline) return out.toByteArray()
                val want = minOf(remaining, buf.size, maxBody - out.size())
                val n = input.read(buf, 0, want)
                if (n <= 0) return out.toByteArray()
                out.write(buf, 0, n)
                remaining -= n
            }
            readLine(input)
        }
        return out.toByteArray()
    }
}
