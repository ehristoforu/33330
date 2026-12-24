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
    private const val MAX_TLS_RECORD = 16384
    private const val BODY_SAMPLE_LIMIT = 64 * 1024
    private const val MIN_SIGNATURE_BYTES = 512
    private val htmlMarker = Regex("<!doctype\\s+html|<html\\b")
    private val captchaForm = Regex("<(?:form|div)[^>]*(?:id|class)\\s*=\\s*['\" ][^>]*\\b(?:g-recaptcha|captcha-form)\\b|<form[^>]*action\\s*=\\s*['\"][^'\"]*(?:/sorry/|consent\\.google\\.)", RegexOption.DOT_MATCHES_ALL)
    private val webChallenge = Regex("<title[^>]*>[^<]*(?:just a moment|attention required|access denied|security check|login checkpoint)|(?:id|class)\\s*=\\s*['\"][^'\"]*(?:cf-challenge|challenge-form|hcaptcha)")
    private val youtubeConsent = Regex("consent\\.youtube\\.com|consent\\.google\\.com|before you continue to youtube|continue to youtube|consent\\.youtube")
    private val youtubeTitle = Regex("<title[^>]*>[^<]*youtube")
    private val discordTitle = Regex("<title[^>]*>[^<]*discord")
    private const val EXT_SERVER_NAME = 0x0000
    private const val EXT_ALPN = 0x0010
    private const val EXT_PADDING = 0x0015
    private const val EXT_SUPPORTED_GROUPS = 0x000a
    private const val EXT_EC_POINT_FORMATS = 0x000b
    private const val EXT_SIGNATURE_ALGORITHMS = 0x000d
    private const val EXT_SUPPORTED_VERSIONS = 0x002b

    private val cipherSuites = intArrayOf(
        0x1301,
        0x1302,
        0x1303,
        0xc02b,
        0xc02f,
        0xc030,
        0xcca8,
        0xcca9,
    )

    private val signatureAlgorithms = intArrayOf(
        0x0804,
        0x0403,
        0x0401,
        0x0805,
        0x0503,
        0x0501,
        0x0806,
        0x0603,
    )

    private val supportedGroups = intArrayOf(0x001d, 0x0017, 0x0018)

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
                val hello = buildClientHello(cleanHost, targetSize)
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

    fun responseSignatureError(host: String, sample: ByteArray): String? {
        if (sample.size < MIN_SIGNATURE_BYTES) return null
        val cleanHost = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
        val text = String(sample, Charsets.UTF_8).lowercase(Locale.ROOT)
        return when (cleanHost) {
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> youtubeSignatureError(text)
            "discord.com", "www.discord.com" -> discordSignatureError(text)
            else -> null
        }
    }

    private fun youtubeSignatureError(text: String): String? {
        if (youtubeConsent.containsMatchIn(text)) return null
        if (captchaForm.containsMatchIn(text) || webChallenge.containsMatchIn(text)) return "captcha_or_consent"
        val html = htmlMarker.containsMatchIn(text)
        val bootstrap = text.contains("ytcfg.set") || text.contains("ytinitialdata") || text.contains("<ytd-app")
        val identity = text.contains("innertube_") || youtubeTitle.containsMatchIn(text)
        return if (html && bootstrap && identity) null else "not_youtube_html"
    }

    private fun discordSignatureError(text: String): String? {
        if (captchaForm.containsMatchIn(text) || webChallenge.containsMatchIn(text)) return "captcha_or_consent"
        val html = htmlMarker.containsMatchIn(text)
        val identity = discordTitle.containsMatchIn(text)
        val service = text.contains("discord.com/app") || text.contains("discord.com/assets/") ||
            text.contains("/channels/@me") || text.contains("discord.com/login")
        return if (html && identity && service) null else "not_discord_html"
    }

    private data class BodySample(val bytes: Long, val sample: ByteArray)

    private data class BodyRead(val sample: BodySample, val error: Throwable?)

    private fun readBodyCatching(input: InputStream, limit: Int): BodyRead {
        val sample = ByteArrayOutputStream(minOf(limit, BODY_SAMPLE_LIMIT))
        val buffer = ByteArray(minOf(8192, maxOf(limit, 1)))
        var total = 0L
        while (total < limit) {
            try {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
                if (n < 0) break
                val room = BODY_SAMPLE_LIMIT - sample.size()
                if (room > 0) sample.write(buffer, 0, minOf(n, room))
                total += n
            } catch (t: Throwable) {
                return BodyRead(BodySample(total, sample.toByteArray()), t)
            }
        }
        return BodyRead(BodySample(total, sample.toByteArray()), null)
    }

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
    ): ByteArray {
        val hostBytes = host.trim().toByteArray(Charsets.US_ASCII)
        require(hostBytes.isNotEmpty() && hostBytes.size <= 255) { "host length must be 1..255" }
        require(targetSize in 128..MAX_TLS_RECORD) { "targetSize must be 128..$MAX_TLS_RECORD" }
        val rand = random ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
        require(rand.size == 32) { "random must be 32 bytes" }

        val extensions = ByteArrayOutputStream()
        writeExtension(extensions, EXT_SERVER_NAME, serverNameData(hostBytes))
        writeExtension(extensions, EXT_SUPPORTED_GROUPS, u16List(supportedGroups))
        writeExtension(extensions, EXT_EC_POINT_FORMATS, byteArrayOf(0x01, 0x00))
        writeExtension(extensions, EXT_SIGNATURE_ALGORITHMS, u16List(signatureAlgorithms))
        writeExtension(extensions, EXT_SUPPORTED_VERSIONS, byteArrayOf(0x04, 0x03, 0x04, 0x03, 0x03))
        writeExtension(extensions, EXT_ALPN, alpnData())
        val baseExtensions = extensions.toByteArray()

        val fixedSize = 2 + 32 + 1 + 2 + cipherSuites.size * 2 + 2
        val beforePadding = 5 + 4 + fixedSize + 2 + baseExtensions.size
        val paddingData = targetSize - beforePadding - 4
        require(paddingData >= 0) { "targetSize too small for ClientHello" }
        writeExtension(extensions, EXT_PADDING, ByteArray(paddingData))

        val extBytes = extensions.toByteArray()
        val body = ByteArrayOutputStream(fixedSize + 2 + extBytes.size)
        writeU16(body, 0x0303)
        body.write(rand)
        writeU8(body, 0)
        writeU16(body, cipherSuites.size * 2)
        cipherSuites.forEach { writeU16(body, it) }
        writeU8(body, 1)
        writeU8(body, 0)
        writeU16(body, extBytes.size)
        body.write(extBytes)
        val bodyBytes = body.toByteArray()

        val record = ByteArrayOutputStream(5 + 4 + bodyBytes.size)
        writeU8(record, 0x16)
        writeU16(record, 0x0301)
        writeU16(record, 4 + bodyBytes.size)
        writeU8(record, 0x01)
        writeU24(record, bodyBytes.size)
        record.write(bodyBytes)
        val hello = record.toByteArray()
        check(hello.size == targetSize) { "unexpected ClientHello size ${hello.size}" }
        return hello
    }

    fun inspectClientHello(bytes: ByteArray): ClientHelloInfo {
        require(bytes.size >= 9) { "short TLS record" }
        val recordLength = u16(bytes, 3)
        val handshakeType = bytes[5].toInt() and 0xff
        require(handshakeType == 0x01) { "not ClientHello" }
        val handshakeLength = u24(bytes, 6)
        var pos = 9 + 2 + 32
        val sessionLen = bytes[pos].toInt() and 0xff
        pos += 1 + sessionLen
        val cipherLen = u16(bytes, pos)
        pos += 2 + cipherLen
        val compressionLen = bytes[pos].toInt() and 0xff
        pos += 1 + compressionLen
        val extLen = u16(bytes, pos)
        pos += 2
        val end = minOf(pos + extLen, bytes.size)
        val types = ArrayList<Int>()
        var sni = ""
        while (pos + 4 <= end) {
            val type = u16(bytes, pos)
            val len = u16(bytes, pos + 2)
            pos += 4
            if (pos + len > bytes.size) break
            types += type
            if (type == EXT_SERVER_NAME && len >= 5) {
                val nameLen = u16(bytes, pos + 3)
                if (pos + 5 + nameLen <= bytes.size) {
                    sni = String(bytes, pos + 5, nameLen, Charsets.US_ASCII)
                }
            }
            pos += len
        }
        return ClientHelloInfo(
            totalSize = bytes.size,
            recordLength = recordLength,
            handshakeLength = handshakeLength,
            sni = sni,
            extensionTypes = types,
        )
    }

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

    private fun readUpTo(input: InputStream, limit: Int): Int {
        if (limit <= 0) return 0
        val buffer = ByteArray(limit)
        return input.read(buffer)
    }

    private fun writeSocksConnect(output: java.io.OutputStream, host: String, port: Int) {
        val hostBytes = host.toByteArray(Charsets.US_ASCII)
        val request = ByteArrayOutputStream(7 + hostBytes.size)
        writeU8(request, 0x05)
        writeU8(request, 0x01)
        writeU8(request, 0x00)
        writeU8(request, 0x03)
        writeU8(request, hostBytes.size)
        request.write(hostBytes)
        writeU16(request, port.coerceIn(1, 65535))
        output.write(request.toByteArray())
        output.flush()
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(out, read, count - read)
            if (n < 0) throw EOFException("unexpected EOF")
            read += n
        }
        return out
    }

    private fun skipExactly(input: InputStream, count: Int) {
        readExactly(input, count)
    }

    private fun serverNameData(hostBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(5 + hostBytes.size)
        writeU16(out, 3 + hostBytes.size)
        writeU8(out, 0x00)
        writeU16(out, hostBytes.size)
        out.write(hostBytes)
        return out.toByteArray()
    }

    private fun u16List(values: IntArray): ByteArray {
        val out = ByteArrayOutputStream(2 + values.size * 2)
        writeU16(out, values.size * 2)
        values.forEach { writeU16(out, it) }
        return out.toByteArray()
    }

    private fun alpnData(): ByteArray {
        val protocols = listOf("h2", "http/1.1")
        val out = ByteArrayOutputStream()
        val list = ByteArrayOutputStream()
        protocols.forEach { p ->
            val b = p.toByteArray(Charsets.US_ASCII)
            writeU8(list, b.size)
            list.write(b)
        }
        val bytes = list.toByteArray()
        writeU16(out, bytes.size)
        out.write(bytes)
        return out.toByteArray()
    }

    private fun writeExtension(out: ByteArrayOutputStream, type: Int, data: ByteArray) {
        writeU16(out, type)
        writeU16(out, data.size)
        out.write(data)
    }

    private fun writeU8(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xff)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xff)
        out.write(value and 0xff)
    }

    private fun writeU24(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 16) and 0xff)
        out.write((value ushr 8) and 0xff)
        out.write(value and 0xff)
    }

    private fun u16(bytes: ByteArray, pos: Int): Int =
        ((bytes[pos].toInt() and 0xff) shl 8) or (bytes[pos + 1].toInt() and 0xff)

    private fun u24(bytes: ByteArray, pos: Int): Int =
        ((bytes[pos].toInt() and 0xff) shl 16) or
            ((bytes[pos + 1].toInt() and 0xff) shl 8) or
            (bytes[pos + 2].toInt() and 0xff)
}
