package dev.framecraft.app.tunnel

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object DirectWire {
    fun request(
        url: String,
        maxBody: Int = 1 shl 20,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 12_000,
    ): HttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", "FrameCraft-Probe")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Connection", "close")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBody) {
                    val n = input.read(buf, 0, minOf(buf.size, maxBody - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            } ?: ByteArray(0)
            return HttpResult(code, body)
        } catch (e: Throwable) {
            if (e is IOException) throw e
            throw IOException(e.message ?: e.javaClass.simpleName, e)
        } finally {
            conn.disconnect()
        }
    }
}
