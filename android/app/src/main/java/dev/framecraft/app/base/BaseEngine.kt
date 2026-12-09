package dev.framecraft.app.base

import android.content.Context
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import java.net.InetSocketAddress
import java.net.Socket

object BaseEngine {
    const val HOST = "127.0.0.1"
    const val PORT = 1080

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    fun isRunning(): Boolean = running.get()

    fun start(context: Context, strategy: BaseStrategy, sni: String = "www.google.com"): Int {
        val args = BaseStrategies.argsFor(context, strategy, HOST, PORT, sni)
        running.set(true)
        val rc = runCatching { DesyncProxy.jniStartProxy(args) }
            .getOrElse { -1 }
        if (rc != 0) running.set(false)
        return rc
    }

    fun stop() {
        running.set(false)
        runCatching { DesyncProxy.jniStopProxy() }
    }

    fun waitSocks(timeoutMs: Long = 4000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCatching {
                Socket().use { it.connect(InetSocketAddress(HOST, PORT), 300) }
                return true
            }
            Thread.sleep(120)
        }
        return false
    }

    fun pickStrategy(
        context: Context,
        probeHost: String,
        log: (String) -> Unit,
    ): String? {
        val strategies = BaseStrategies.candidates(context)
        if (strategies.isEmpty()) {
            log("BASE|стратегии не найдены")
            return null
        }
        for ((i, s) in strategies.withIndex()) {
            log("BASE|проверка ${i + 1}/${strategies.size}: ${s.label}")
            if (start(context, s, s.sni.ifBlank { probeHost }) != 0) {
                log("BASE|движок не поднялся")
                continue
            }
            val ok = waitSocks(2500) && probe(probeHost, 4000)
            stop()
            if (ok) {
                log("BASE|подходит ${s.label}")
                return s.id
            }
            Thread.sleep(150)
        }
        log("BASE|ни одна стратегия не прошла проверку")
        return null
    }

    fun probe(host: String, timeoutMs: Int): Boolean {
        var sock: Socket? = null
        return try {
            val s = Socket().apply { connect(InetSocketAddress(HOST, PORT), timeoutMs) }
            sock = s
            runCatching {
                s.soTimeout = timeoutMs
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                out.write(byteArrayOf(5, 1, 0))
                out.flush()
                val hello = ByteArray(2)
                if (inp.read(hello) != 2 || hello[0] != 5.toByte() || hello[1] != 0.toByte()) {
                    return@runCatching false
                }
                val target = host.toByteArray()
                out.write(byteArrayOf(5, 1, 0, 3, target.size.toByte()))
                out.write(target)
                out.write(byteArrayOf(1, 0xBB.toByte()))
                out.flush()
                val reply = ByteArray(4)
                if (inp.read(reply) != 4 || reply[1] != 0.toByte()) {
                    return@runCatching false
                }
                val skip = when (reply[3].toInt()) {
                    1 -> 4
                    4 -> 16
                    3 -> inp.read().coerceAtLeast(0)
                    else -> return@runCatching false
                }
                skipBytes(inp, skip + 2)
                val ssl = SSLSocketFactory.getDefault()
                    .createSocket(sock, host, 443, true) as SSLSocket
                ssl.soTimeout = timeoutMs
                ssl.startHandshake()
                ssl.close()
                true
            }.getOrDefault(false)
        } finally {
            sock?.let { s -> runCatching { s.close() } }
        }
    }

    private fun skipBytes(inp: java.io.InputStream, count: Int) {
        var left = count
        val buf = ByteArray(64)
        while (left > 0) {
            val n = inp.read(buf, 0, minOf(buf.size, left))
            if (n <= 0) return
            left -= n
        }
    }
}
