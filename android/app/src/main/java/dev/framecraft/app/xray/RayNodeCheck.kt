package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.tunnel.ProbePolicy
import dev.framecraft.app.tunnel.Socks5Wire
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class RayNodeCheckResult(
    val fingerprint: String,
    val latencyMs: Int? = null,
    val exitIp: String = "",
    val country: String = "",
    val downloadMbps: Double = 0.0,
    val directIp: String = "",
    val error: String = "",
)

object RayNodeCheck {
    private const val SPEED_URL = "https://speed.cloudflare.com/__down?bytes=3000000"
    private const val READY_TIMEOUT_MS = 8_000L

    private fun nextPort(): Int = ServerSocket(0).use { it.localPort }

    private fun directExitIp(): String {
        for (url in ProbePolicy.exitInfoUrls) {
            val body = runCatching {
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 4_000
                connection.readTimeout = 4_000
                connection.instanceFollowRedirects = true
                try {
                    if (!ProbePolicy.isPreferred(connection.responseCode)) return@runCatching ""
                    connection.inputStream.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4_096)
                        var total = 0
                        while (total < 8_192) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            val take = minOf(read, 8_192 - total)
                            out.write(buffer, 0, take)
                            total += take
                        }
                        String(out.toByteArray(), Charsets.UTF_8)
                    }
                } finally {
                    connection.disconnect()
                }
            }.getOrDefault("")
            if (body.isNotEmpty()) {
                val ip = ProbePolicy.parseBody(body).first
                if (ip.isNotEmpty()) return ip
            }
        }
        return ""
    }

    private data class Body(val code: Int, val bytes: ByteArray, val elapsedMs: Int) {
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    private fun request(port: Int, user: String, pass: String, url: String, timeoutMs: Int, maxBody: Int): Body? =
        runCatching {
            val started = System.nanoTime()
            val result = Socks5Wire.request(
                socksPort = port,
                user = user,
                pass = pass,
                url = url,
                maxBody = maxBody,
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
                totalTimeoutMs = timeoutMs.toLong() + 2_000L,
            )
            val elapsed = ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(0)
            Body(result.code, result.body, elapsed)
        }.getOrNull()

    private class NodeProcess(
        private val process: Process,
        private val dir: File,
        val socksPort: Int,
        val username: String,
        val password: String,
        val lastLine: AtomicReference<String>,
    ) : AutoCloseable {
        private val reader = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream)).use { input ->
                    while (true) {
                        val line = input.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) lastLine.set(XrayLogRedactor.redact(trimmed).take(160))
                    }
                }
            }
        }.apply { isDaemon = true; name = "framecraft-ray-check"; start() }

        override fun close() {
            runCatching { process.destroy() }
            if (!runCatching { process.waitFor(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                runCatching { process.destroyForcibly() }
                runCatching { process.waitFor(600, TimeUnit.MILLISECONDS) }
            }
            reader.interrupt()
            runCatching { dir.deleteRecursively() }
        }
    }

    private fun launch(context: Context, node: XrayNode): Result<NodeProcess> = runCatching {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libframecraft_xray.so")
        require(binary.isFile) { UiText.get(R.string.ui_modul_ray_ne_nayden) }
        val socksPort = nextPort()
        val user = UUID.randomUUID().toString()
        val pass = UUID.randomUUID().toString()
        val generated = XrayConfigBuilder.build(
            nodes = listOf(node),
            probeUrl = RayDelayTest.PROBE_URL,
            socksPort = socksPort,
            username = user,
            password = pass,
            allocatePort = { _, _ -> nextPort() },
            options = RayBuildOptions(engine = RayConfig.ENGINE_AUTO, balancer = RayConfig.BALANCER_MANUAL),
        ).getOrThrow()
        val dir = File(context.noBackupFilesDir, "xray/test-${System.nanoTime()}")
        require(dir.mkdirs() || dir.isDirectory) { UiText.get(R.string.ui_net_kataloga_testa) }
        dir.setReadable(false, false)
        dir.setWritable(false, false)
        dir.setExecutable(false, false)
        dir.setReadable(true, true)
        dir.setWritable(true, true)
        dir.setExecutable(true, true)
        val singFile = File(dir, "singbox.json").also { it.writeText(generated.singBoxJson, Charsets.UTF_8) }
        val xrayFile = generated.xrayJson?.let { content -> File(dir, "xray.json").also { it.writeText(content, Charsets.UTF_8) } }
        val platformFile = File(dir, "platform.json")
        XrayPlatformSnapshot.write(context, platformFile)
        val command = ArrayList<String>()
        command += binary.absolutePath
        command += listOf("--singbox-file", singFile.absolutePath, "--data-dir", dir.absolutePath)
        if (xrayFile != null) command += listOf("--xray-file", xrayFile.absolutePath)
        val dns = XrayRuntime.systemDnsServers(context)
        if (dns.isNotEmpty()) command += listOf("--dns-server", dns.joinToString(","))
        if (platformFile.exists()) command += listOf("--platform-file", platformFile.absolutePath)
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.directory(binary.parentFile)
        builder.environment()["HOME"] = dir.absolutePath
        val process = builder.start()
        val lastLine = AtomicReference("")
        val launch = NodeProcess(process, dir, generated.socksPort, generated.username, generated.password, lastLine)
        val ready = SocksProbe.waitReady(generated.socksPort, generated.username, generated.password, READY_TIMEOUT_MS) {
            process.isAlive
        }
        if (!ready) {
            val reason = lastLine.get().ifBlank { UiText.get(R.string.ui_yadro_ne_zapustilos) }
            runCatching { launch.close() }
            error(reason)
        }
        launch
    }

    fun check(context: Context, node: XrayNode, timeoutMs: Int = 8_000): RayNodeCheckResult {
        RayDelayTest.cleanupStale(context)
        val launched = launch(context, node)
        val process = launched.getOrElse { failure ->
            return RayNodeCheckResult(node.fingerprint, error = failure.message ?: UiText.get(R.string.ui_oshibka_proverki_00d53b))
        }
        try {
            val latency = request(process.socksPort, process.username, process.password, RayDelayTest.PROBE_URL, timeoutMs, 2048)
            if (latency == null || !ProbePolicy.isPreferred(latency.code)) {
                return RayNodeCheckResult(node.fingerprint, error = UiText.get(R.string.ui_net_otveta))
            }
            var exitIp = ""
            var country = ""
            for (url in ProbePolicy.exitInfoUrls) {
                val info = request(process.socksPort, process.username, process.password, url, timeoutMs, 8192) ?: continue
                if (!ProbePolicy.isPreferred(info.code)) continue
                val parsed = ProbePolicy.parseBody(info.text)
                if (parsed.first.isNotEmpty()) {
                    exitIp = parsed.first
                    country = parsed.second
                    break
                }
            }
            val directIp = if (exitIp.isNotEmpty()) directExitIp() else ""
            val speed = request(process.socksPort, process.username, process.password, SPEED_URL, 15_000, 3_000_000)
            var mbps = 0.0
            if (speed != null && ProbePolicy.isPreferred(speed.code) && speed.elapsedMs > 0) {
                val bits = speed.bytes.size.toLong() * 8L
                mbps = (bits.toDouble() / 1_000_000.0) / (speed.elapsedMs.toDouble() / 1000.0)
            }
            return RayNodeCheckResult(
                fingerprint = node.fingerprint,
                latencyMs = latency.elapsedMs,
                exitIp = exitIp,
                country = country,
                downloadMbps = mbps,
                directIp = directIp,
            )
        } catch (t: Throwable) {
            return RayNodeCheckResult(node.fingerprint, error = t.message ?: UiText.get(R.string.ui_oshibka_proverki_00d53b))
        } finally {
            runCatching { process.close() }
        }
    }
}
