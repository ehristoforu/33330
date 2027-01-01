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
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class RayDelayResult(
    val fingerprint: String,
    val latencyMs: Int? = null,
    val error: String = "",
)

object RayDelayTest {
    const val PROBE_URL = "http://cp.cloudflare.com/generate_204"
    const val DEFAULT_TIMEOUT_MS = 6_000
    private const val READY_TIMEOUT_MS = 9_000L

    internal fun measureLatency(
        port: Int,
        user: String,
        pass: String,
        url: String,
        timeoutMs: Int,
        request: (Int, String, String, String, Int) -> Int?,
    ): RayDelayResult {
        val started = System.nanoTime()
        val code = runCatching { request(port, user, pass, url, timeoutMs) }.getOrNull()
        val elapsed = ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(0)
        return if (code != null && ProbePolicy.isPreferred(code)) {
            RayDelayResult("", latencyMs = elapsed)
        } else {
            RayDelayResult("", error = if (code == null) UiText.get(R.string.ui_net_otveta) else UiText.get(R.string.ui_kod, code))
        }
    }

    private fun requestThroughSocks(port: Int, user: String, pass: String, url: String, timeoutMs: Int): Int? =
        runCatching {
            Socks5Wire.request(
                socksPort = port,
                user = user,
                pass = pass,
                url = url,
                maxBody = 2048,
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
                totalTimeoutMs = timeoutMs.toLong() + 1_500L,
            ).code
        }.getOrNull()

    private fun nextPort(): Int = ServerSocket(0).use { it.localPort }

    internal fun cleanupStale(context: Context) {
        val parent = File(context.noBackupFilesDir, "xray")
        val cutoff = System.currentTimeMillis() - 10 * 60_000L
        parent.listFiles()?.forEach { dir ->
            if (dir.isDirectory && dir.name.startsWith("test-") && dir.lastModified() < cutoff) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    private fun startCore(
        context: Context,
        node: XrayNode,
        probeUrl: String,
        timeoutMs: Int,
    ): Result<Pair<RayLaunch, RayDelayResult>> = runCatching {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libframecraft_xray.so")
        require(binary.isFile) { UiText.get(R.string.ui_modul_ray_ne_nayden) }
        val socksPort = nextPort()
        val user = UUID.randomUUID().toString()
        val pass = UUID.randomUUID().toString()
        val generated = XrayConfigBuilder.build(
            nodes = listOf(node),
            probeUrl = probeUrl,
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
        val xrayFile = generated.xrayJson?.let { File(dir, "xray.json").also { f -> f.writeText(it, Charsets.UTF_8) } }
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
        val launch = RayLaunch(process, dir, generated.socksPort, generated.username, generated.password, lastLine)
        val ready = SocksProbe.waitReady(generated.socksPort, generated.username, generated.password, READY_TIMEOUT_MS) {
            process.isAlive
        }
        if (!ready) {
            val reason = lastLine.get().ifBlank { UiText.get(R.string.ui_yadro_ne_zapustilos) }
            runCatching { launch.close() }
            error(reason)
        }
        val measured = try {
            measureLatency(
                generated.socksPort, generated.username, generated.password, probeUrl, timeoutMs,
                ::requestThroughSocks,
            )
        } catch (t: Throwable) {
            runCatching { launch.close() }
            throw t
        }
        launch to measured.copy(fingerprint = node.fingerprint)
    }

    private class RayLaunch(
        private val process: Process,
        private val dir: File,
        val socksPort: Int,
        val username: String,
        val password: String,
        private val lastLine: AtomicReference<String>,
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
        }.apply { isDaemon = true; name = "framecraft-ray-delay"; start() }

        fun alive(): Boolean = process.isAlive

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

    fun test(
        context: Context,
        node: XrayNode,
        probeUrl: String = PROBE_URL,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): RayDelayResult {
        cleanupStale(context)
        val started = startCore(context, node, probeUrl, timeoutMs)
        val value = started.getOrNull()
        if (value != null) {
            val (launch, result) = value
            runCatching { launch.close() }
            return result
        }
        return RayDelayResult(node.fingerprint, error = started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_oshibka_testa))
    }

    fun testAll(
        context: Context,
        nodes: List<XrayNode>,
        probeUrl: String = PROBE_URL,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        concurrency: Int = 2,
        onResult: (RayDelayResult) -> Unit = {},
    ): List<RayDelayResult> {
        if (nodes.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(concurrency.coerceIn(1, 4)) { runnable ->
            Thread(runnable, "framecraft-ray-delay-pool").apply { isDaemon = true }
        }
        return try {
            val futures = nodes.map { node ->
                pool.submit(Callable {
                    val result = test(context, node, probeUrl, timeoutMs).copy(fingerprint = node.fingerprint)
                    runCatching { onResult(result) }
                    result
                })
            }
            futures.mapIndexed { index, future ->
                runCatching { future.get((timeoutMs + READY_TIMEOUT_MS + 5_000L), TimeUnit.MILLISECONDS) }
                    .getOrElse { RayDelayResult(nodes[index].fingerprint, error = UiText.get(R.string.ui_taymaut)) }
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
