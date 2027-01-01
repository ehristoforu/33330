package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.TgRemoteProxy
import dev.framecraft.app.network.FrameCraftNetworkHelper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class TgRemoteCancelled : Exception()

internal class TgRemoteIo {
    private val countryCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var cancelled = false
    @Volatile private var activeProcess: Process? = null
    private val connections = java.util.concurrent.CopyOnWriteArraySet<HttpURLConnection>()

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
                    if (out.size() + read > maxBytes) throw IOException(UiText.get(R.string.ui_otvet_istochnika_slishkom_bolshoy))
                    out.write(buffer, 0, read)
                }
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        } finally {
            connections.remove(connection)
            runCatching { connection.disconnect() }
        }
    }

    fun fetchCountry(server: String): String {
        val space = server.indexOf(' ')
        if (space >= 0) return ""
        countryCache[server]?.let { return it }
        val ip = runCatching {
            val addr = java.net.InetAddress.getByName(server)
            addr.hostAddress?.substringBefore('%').orEmpty()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: server
        val conn = URL("https://api.country.is/$ip").openConnection() as HttpURLConnection
        connections.add(conn)
        try {
            conn.connectTimeout = 1_500
            conn.readTimeout = 1_500
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "FrameCraft/1.0")
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode !in 200..299) return ""
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = JSONObject(body).optString("country").trim().uppercase()
            val valid = if (code.length == 2 && code.all { it in 'A'..'Z' }) code else ""
            if (valid.isNotBlank()) countryCache[server] = valid
            return valid
        } catch (_: Throwable) {
            return ""
        } finally {
            connections.remove(conn)
            runCatching { conn.disconnect() }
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
        if (!binary.exists()) throw IOException(UiText.get(R.string.ui_proverschik_ne_zapuschen_libframecraft_tgcheck_s))
        val args = mutableListOf(
            binary.absolutePath,
            "-timeout", timeout.toString(),
            "-concurrency", concurrency.toString(),
        )
        val dns = runCatching { FrameCraftNetworkHelper.dnsServers(context) }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.contains('%') && it != "::1" }
            .distinct()
        if (dns.isNotEmpty()) {
            args += "-dns"
            args += dns.joinToString(",")
        }
        val process = try {
            ProcessBuilder(args)
                .redirectErrorStream(false)
                .start()
        } catch (t: Throwable) {
            throw IOException(UiText.get(R.string.ui_ne_udalos_zapustit_proverschik, t.message ?: t.javaClass.simpleName))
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
        val waves = if (proxies.isEmpty()) 1 else (proxies.size + concurrency.coerceAtLeast(1) - 1) / concurrency.coerceAtLeast(1)
        val budgetMs = waves.toLong() * (timeout + 9L) * 1000L + 20_000L
        val timedOut = AtomicBoolean(false)
        val watchdog = thread(name = "tgcheck-watchdog", isDaemon = true) {
            try {
                Thread.sleep(budgetMs)
            } catch (_: InterruptedException) {
                return@thread
            }
            if (process.isAlive) {
                timedOut.set(true)
                process.destroyForcibly()
            }
        }
        val received = HashSet<Int>()
        try {
            val reader = process.inputStream.bufferedReader()
            try {
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    checkCancelled()
                    val parsed = TgRemoteParser.parseResultLine(line) ?: continue
                    if (received.add(parsed.index)) onResult(parsed)
                    if (received.size >= proxies.size) break
                }
            } finally {
                runCatching { reader.close() }
            }
            val allReceived = received.size >= proxies.size
            if (allReceived) {
                if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    process.destroy()
                    if (!process.waitFor(700, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                }
            } else {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    timedOut.set(true)
                    process.destroyForcibly()
                    process.waitFor(700, TimeUnit.MILLISECONDS)
                }
            }
            inputThread.join(1000)
            errThread.join(500)
            checkCancelled()
            if (!allReceived && timedOut.get()) throw IOException(UiText.get(R.string.ui_proverka_ostanovlena_po_taymautu))
            if (!allReceived) {
                val code = if (process.isAlive) -1 else process.exitValue()
                if (code != 0) {
                    val detail = stderr.toString().trim().lines().firstOrNull()?.take(160).orEmpty()
                    throw IOException(if (detail.isBlank()) UiText.get(R.string.ui_proverschik_zavershilsya_s_kodom, code) else detail)
                }
            }
        } finally {
            watchdog.interrupt()
            runCatching { if (process.isAlive) process.destroyForcibly() }
            activeProcess = null
        }
    }
}
