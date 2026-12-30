package dev.framecraft.app.connect

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

internal object LanternControl {
    @Volatile var token: String = ""
    @Volatile var socketPath: String = ""

    fun available(): Boolean = token.isNotBlank() && socketPath.isNotBlank()

    fun request(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 700): JSONObject {
        val currentToken = token
        val currentPath = socketPath
        check(currentToken.isNotBlank() && currentPath.isNotBlank()) { "Lantern control is unavailable" }
        val request = JSONObject().apply {
            put("method", method)
            put("path", path)
            put("token", currentToken)
            if (body != null) put("body", body)
        }.toString() + "\n"
        if (currentPath.startsWith("127.0.0.1:")) {
            val port = currentPath.substringAfter(':').toInt()
            return Socket().use { tcp ->
                tcp.soTimeout = timeoutMs
                tcp.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                tcp.outputStream.write(request.toByteArray(Charsets.UTF_8))
                tcp.outputStream.flush()
                val line = BufferedReader(InputStreamReader(tcp.inputStream)).readLine()
                check(!line.isNullOrBlank()) { "Lantern control returned no data" }
                JSONObject(line)
            }
        }
        return LocalSocket().use { socket ->
            val namespace = if (currentPath.startsWith("@")) {
                LocalSocketAddress.Namespace.ABSTRACT
            } else {
                LocalSocketAddress.Namespace.FILESYSTEM
            }
            socket.connect(LocalSocketAddress(currentPath.removePrefix("@"), namespace))
            socket.soTimeout = timeoutMs
            socket.outputStream.write(request.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
            val line = BufferedReader(InputStreamReader(socket.inputStream)).readLine()
            check(!line.isNullOrBlank()) { "Lantern control returned no data" }
            JSONObject(line)
        }
    }

    fun alive(timeoutMs: Int = 800): Boolean =
        available() && runCatching { request("GET", "/health", timeoutMs = timeoutMs) }.isSuccess
}

internal object LanternHealth {
    private const val FRONT_PATH_TRIGGERS = 3
    private const val FRONT_PATH_SPAN_MS = 60_000L
    private const val KEEPALIVE_TRIGGERS = 2
    private const val KEEPALIVE_SPAN_MS = 60_000L
    private const val DEAD_SOCKET_TRIGGERS = 5
    private const val DEAD_SOCKET_SPAN_MS = 60_000L
    private const val VERDICT_COOLDOWN_MS = 90_000L

    @Volatile var onVerdict: ((String) -> Unit)? = null

    private val lock = Any()
    private val frontPath = ArrayDeque<Long>()
    private val keepalive = ArrayDeque<Long>()
    private val deadSocket = ArrayDeque<Long>()
    private var verdictAt = 0L
    private var verdictInFlight = false

    fun feed(line: String, sessionActive: Boolean) {
        val callback = onVerdict ?: return
        if (!sessionActive) return
        val now = SystemClock.elapsedRealtime()
        var reason: String? = null
        synchronized(lock) {
            if (verdictInFlight) return
            if (verdictAt != 0L && now - verdictAt < VERDICT_COOLDOWN_MS) return
            reason = when {
                line.contains("mutableautoselect") &&
                    (line.contains("i/o timeout") || line.contains("context deadline exceeded")) ->
                    push(frontPath, now, FRONT_PATH_TRIGGERS, FRONT_PATH_SPAN_MS, "front-path")
                line.contains("no recent network activity") ->
                    push(keepalive, now, KEEPALIVE_TRIGGERS, KEEPALIVE_SPAN_MS, "keepalive")
                line.contains("endpoint not connected") ->
                    push(deadSocket, now, DEAD_SOCKET_TRIGGERS, DEAD_SOCKET_SPAN_MS, "dead-socket")
                else -> null
            }
            if (reason != null) {
                verdictAt = now
                verdictInFlight = true
                frontPath.clear()
                keepalive.clear()
                deadSocket.clear()
            }
        }
        val verdict = reason
        if (verdict != null) callback(verdict)
    }

    private fun push(queue: ArrayDeque<Long>, now: Long, limit: Int, span: Long, reason: String): String? {
        queue.addLast(now)
        while (queue.size > limit || (queue.isNotEmpty() && now - queue.first() > span)) {
            queue.removeFirst()
            if (queue.isEmpty()) return null
        }
        return if (queue.size >= limit) reason else null
    }

    fun handled() {
        synchronized(lock) { verdictInFlight = false }
    }

    fun reset() {
        synchronized(lock) {
            frontPath.clear()
            keepalive.clear()
            deadSocket.clear()
            verdictAt = 0L
            verdictInFlight = false
        }
    }
}

internal object LanternLogGate {
    private val digits = Regex("\\d+")
    private val brackets = Regex("\\[[^\\]]{0,60}\\]")
    private val windows = HashMap<String, Long>()
    private val counts = HashMap<String, Int>()

    fun shouldEmit(lower: String): Boolean = synchronized(windows) {
        val now = SystemClock.elapsedRealtime()
        val key = brackets.replace(digits.replace(lower, "#"), "[]").take(140)
        val start = windows[key]
        if (start == null || now - start > 60_000L) {
            if (windows.size >= 48) {
                val oldest = windows.entries.minByOrNull { it.value }?.key
                if (oldest != null) {
                    windows.remove(oldest)
                    counts.remove(oldest)
                }
            }
            windows[key] = now
            counts[key] = 1
            true
        } else {
            val count = (counts[key] ?: 0) + 1
            counts[key] = count
            count <= 3
        }
    }
}
