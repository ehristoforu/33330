package dev.framecraft.app.base

import android.content.Context
import dev.framecraft.app.data.TgRemoteProxy
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

internal class TgRemoteCancelled : Exception()

internal class TgRemoteIo {
    @Volatile private var cancelled = false
    @Volatile private var activeProcess: Process? = null
    private val connections: MutableSet<HttpURLConnection> = java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>().keySet(true)

    fun reset() {
        cancelled = false
    }

    fun cancel() {
        cancelled = true
        connections.forEach { runCatching { it.disconnect() } }
        connections.clear()
        runCatching { activeProcess?.destroy() }
    }

    fun checkCancelled() {
        if (cancelled) throw TgRemoteCancelled()
    }

    fun isCancelled(): Boolean = cancelled

    fun fetchHtml(rawUrl: String, connectMs: Int = 20_000, readMs: Int = 25_000): String {
        checkCancelled()
        val connection = URL(rawUrl).openConnection() as HttpURLConnection
        connections.add(connection)
        try {
            connection.connectTimeout = connectMs
            connection.readTimeout = readMs
            connection.instanceFollowRedirects = true
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) FrameCraft/1.0")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            connection.setRequestProperty("Accept-Language", "ru,en;q=0.8")
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Pragma", "no-cache")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val maxBytes = 512 * 1024
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    checkCancelled()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > maxBytes) throw IOException("Ответ источника слишком большой")
                    out.write(buffer, 0, read)
                }
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        } finally {
            connections.remove(connection)
            runCatching { connection.disconnect() }
        }
    }

    fun runChecker(
        context: Context,
        proxies: List<TgRemoteProxy>,
        timeout: Int,
        concurrency: Int,
        onResult: (TgCheckResult) -> Unit,
    ) {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libframecraft_tgcheck.so")
        if (!binary.exists()) throw IOException("Проверщик недоступен: libframecraft_tgcheck.so не найден")
        val process = try {
            ProcessBuilder(binary.absolutePath, "-timeout", timeout.toString(), "-concurrency", concurrency.toString())
                .redirectErrorStream(false)
                .start()
        } catch (t: Throwable) {
            throw IOException("Не удалось запустить проверщик: ${t.message ?: t.javaClass.simpleName}")
        }
        activeProcess = process
        val stderr = StringBuilder()
        val errThread = thread(name = "tgcheck-stderr", isDaemon = true) {
            runCatching {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (stderr.length < 600) stderr.append(line).append('\n')
                    }
                }
            }
        }
        val inputThread = thread(name = "tgcheck-stdin", isDaemon = true) {
            runCatching {
                process.outputStream.bufferedWriter().use { writer ->
                    proxies.forEachIndexed { index, proxy ->
                        val line = JSONObject()
                            .put("index", index)
                            .put("server", proxy.server)
                            .put("port", proxy.port)
                            .put("secret", proxy.secret)
                            .toString()
                        writer.write(line)
                        writer.newLine()
                    }
                    writer.flush()
                }
            }
        }
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    checkCancelled()
                    if (line.isNotBlank()) TgRemoteParser.parseResultLine(line)?.let(onResult)
                }
            }
            val code = process.waitFor()
            inputThread.join(1000)
            errThread.join(500)
            checkCancelled()
            if (code != 0) {
                val detail = stderr.toString().trim().lines().firstOrNull()?.take(160).orEmpty()
                throw IOException(if (detail.isBlank()) "Проверщик завершился с кодом $code" else detail)
            }
        } finally {
            runCatching { if (process.isAlive) process.destroyForcibly() }
            activeProcess = null
        }
    }
}
