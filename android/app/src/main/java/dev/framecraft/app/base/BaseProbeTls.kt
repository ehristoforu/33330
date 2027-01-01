package dev.framecraft.app.base

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

private const val MAX_TLS_RECORD = 16384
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

internal fun buildBaseClientHello(
    host: String,
    targetSize: Int = BaseProbe.PQ_TLS_TARGET_SIZE,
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

internal fun inspectBaseClientHello(bytes: ByteArray): ClientHelloInfo {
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

internal fun writeU8(out: ByteArrayOutputStream, value: Int) {
    out.write(value and 0xff)
}

internal fun writeU16(out: ByteArrayOutputStream, value: Int) {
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
