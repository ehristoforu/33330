package dev.framecraft.app.base

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class BaseDownloadResult(
    val ok: Boolean,
    val bytes: Long,
    val code: Int = 0,
    val errorKind: String = "",
)

data class BasePqTlsResult(
    val ok: Boolean,
    val responseBytes: Int = 0,
    val errorKind: String = "",
)

data class ClientHelloInfo(
    val totalSize: Int,
    val recordLength: Int,
    val handshakeLength: Int,
    val sni: String,
    val extensionTypes: List<Int>,
)

object BaseProbe {
    const val DEFAULT_MIN_BYTES = 24 * 1024
    const val PQ_TLS_TARGET_SIZE = 1820

    fun download(
        host: String,
        path: String = "/",
        minBytes: Int = DEFAULT_MIN_BYTES,
        timeoutMs: Int = 5000,
        socksPort: Int = BaseEngine.PORT,
    ): BaseDownloadResult {
        val cleanHost = host.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (cleanHost.isEmpty()) return BaseDownloadResult(false, 0, errorKind = "empty_host")
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val timeout = timeoutMs.coerceIn(500, 30_000).toLong()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(BaseEngine.HOST, socksPort))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        return try {
            val request = Request.Builder()
                .url("https://$cleanHost$cleanPath")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) FrameCraft/Base")
                .header("Accept", "*/*")
                .header("Accept-Encoding", "identity")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val stream = response.body?.byteStream()
                if (stream == null) {
                    BaseDownloadResult(false, 0, response.code, "empty_body")
                } else {
                    val limit = minBytes.coerceIn(1, 4 * 1024 * 1024)
                    val read = readBodyCatching(stream, limit)
                    val body = read.sample
                    if (read.error != null) {
                        val kind = if (errorKind(read.error) == "timeout" && body.bytes >= 8 * 1024) {
                            "timeout_body_16kb"
                        } else {
                            errorKind(read.error)
                        }
                        BaseDownloadResult(false, body.bytes, response.code, kind)
                    } else {
                        val signatureError = responseSignatureError(cleanHost, body.sample)
                        if (response.code in 200..299 && body.bytes >= limit && signatureError == null) {
                            BaseDownloadResult(true, body.bytes, response.code)
                        } else {
                            val kind = when {
                                response.code !in 200..299 -> "http_${response.code}"
                                body.bytes < limit -> "short_body"
                                signatureError != null -> signatureError
                                else -> "invalid_body"
                            }
                            BaseDownloadResult(false, body.bytes, response.code, kind)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            BaseDownloadResult(false, 0, errorKind = errorKind(t))
        }
    }

    fun pqTls(
        host: String,
        port: Int = 443,
        timeoutMs: Int = 5000,
        socksPort: Int = BaseEngine.PORT,
        targetSize: Int = PQ_TLS_TARGET_SIZE,
    ): BasePqTlsResult {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return BasePqTlsResult(false, errorKind = "empty_host")
        val timeout = timeoutMs.coerceIn(500, 30_000)
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.soTimeout = timeout
                socket.connect(InetSocketAddress(BaseEngine.HOST, socksPort), timeout)
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                output.write(byteArrayOf(0x05, 0x01, 0x00))
                output.flush()
                val greeting = readExactly(input, 2)
                if (greeting[0].toInt() != 0x05 || greeting[1].toInt() != 0x00) {
                    return BasePqTlsResult(false, errorKind = "socks_auth")
                }
                writeSocksConnect(output, cleanHost, port)
                val reply = readExactly(input, 4)
                if (reply[0].toInt() != 0x05) return BasePqTlsResult(false, errorKind = "socks_proto")
                if (reply[1].toInt() != 0x00) return BasePqTlsResult(false, errorKind = "socks_${reply[1].toInt() and 0xff}")
                when (reply[3].toInt() and 0xff) {
                    0x01 -> skipExactly(input, 6)
                    0x03 -> {
                        val len = readExactly(input, 1)[0].toInt() and 0xff
                        skipExactly(input, len + 2)
                    }
                    0x04 -> skipExactly(input, 18)
                    else -> return BasePqTlsResult(false, errorKind = "socks_atyp")
                }
                val hello = buildBaseClientHello(cleanHost, targetSize)
                output.write(hello)
                output.flush()
                val header = readExactly(input, 5)
                val type = header[0].toInt() and 0xff
                val major = header[1].toInt() and 0xff
                val length = ((header[3].toInt() and 0xff) shl 8) or (header[4].toInt() and 0xff)
                if (type !in 0x14..0x17 || major != 0x03 || length !in 1..18432) {
                    BasePqTlsResult(false, errorKind = "not_tls")
                } else {
                    val probe = readUpTo(input, minOf(length, 64))
                    if (probe <= 0) {
                        BasePqTlsResult(false, errorKind = "empty_tls")
                    } else {
                        BasePqTlsResult(true, responseBytes = 5 + probe)
                    }
                }
            }
        } catch (t: Throwable) {
            BasePqTlsResult(false, errorKind = errorKind(t))
        }
    }

    fun responseSignatureError(host: String, sample: ByteArray): String? =
        checkResponseSignature(host, sample)

    fun udpDnsProbe(timeoutMs: Int = 700, dnsServer: String = "1.1.1.1"): Boolean {
        val query = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x03, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            0x06, 'g'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'g'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            0x03, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0x00, 0x00, 0x01, 0x00, 0x01,
        )
        return try {
            java.net.DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs.coerceIn(100, 3000)
                val addr = java.net.InetAddress.getByName(dnsServer)
                socket.send(java.net.DatagramPacket(query, query.size, addr, 53))
                val buf = ByteArray(256)
                val reply = java.net.DatagramPacket(buf, buf.size)
                socket.receive(reply)
                reply.length >= 12
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun buildClientHello(
        host: String,
        targetSize: Int = PQ_TLS_TARGET_SIZE,
        random: ByteArray? = null,
    ): ByteArray = buildBaseClientHello(host, targetSize, random)

    fun inspectClientHello(bytes: ByteArray): ClientHelloInfo = inspectBaseClientHello(bytes)

    fun errorKind(t: Throwable): String {
        val message = t.message.orEmpty().lowercase()
        return when {
            t is SocketTimeoutException -> "timeout"
            t is SSLException -> "tls"
            t is UnknownHostException -> "dns"
            t is ConnectException -> "connect"
            t is SocketException && (message.contains("reset") || message.contains("broken pipe")) -> "reset"
            t is EOFException -> "eof"
            message.contains("timeout") -> "timeout"
            message.contains("reset") -> "reset"
            else -> t.javaClass.simpleName.ifBlank { "error" }
        }
    }

    internal fun readAtMost(input: InputStream, limit: Int): Long {
        val buffer = ByteArray(minOf(8192, maxOf(limit, 1)))
        var total = 0L
        while (total < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
            if (n < 0) break
            total += n
        }
        return total
    }
}
