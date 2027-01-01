package dev.framecraft.app.base

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

private const val BODY_SAMPLE_LIMIT = 64 * 1024

internal data class BodySample(val bytes: Long, val sample: ByteArray)

internal data class BodyRead(val sample: BodySample, val error: Throwable?)

internal fun readBodyCatching(input: InputStream, limit: Int): BodyRead {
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

internal fun readUpTo(input: InputStream, limit: Int): Int {
    if (limit <= 0) return 0
    val buffer = ByteArray(limit)
    return input.read(buffer)
}

internal fun writeSocksConnect(output: java.io.OutputStream, host: String, port: Int) {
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

internal fun readExactly(input: InputStream, count: Int): ByteArray {
    val out = ByteArray(count)
    var read = 0
    while (read < count) {
        val n = input.read(out, read, count - read)
        if (n < 0) throw EOFException("unexpected EOF")
        read += n
    }
    return out
}

internal fun skipExactly(input: InputStream, count: Int) {
    readExactly(input, count)
}
