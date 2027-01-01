package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.carrier.SocksProbe
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class RayBatchMember(
    val tag: String,
    val state: String = "",
    val averageMs: Int = 0,
    val samples: Int = 0,
    val error: String = "",
)

object RayBatchTest {
    const val MAX_BATCH_NODES = 15
    const val DEFAULT_TIMEOUT_MS = 20_000L

    internal fun parseMemberLine(line: String): RayBatchMember? {
        if (!line.startsWith("XRAY_MEMBER|")) return null
        val fields = line.removePrefix("XRAY_MEMBER|").split('|').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
        }.toMap()
        val tag = fields["tag"].orEmpty()
        if (tag.isNotBlank() && !tag.startsWith("node-")) return null
        return RayBatchMember(
            tag = tag,
            state = fields["state"].orEmpty(),
            averageMs = fields["avg"]?.toIntOrNull() ?: 0,
            samples = fields["samples"]?.toIntOrNull() ?: 0,
            error = fields["error"].orEmpty(),
        )
    }

    internal fun toResults(
        nodes: List<XrayNode>,
        members: Map<String, RayBatchMember>,
    ): List<RayDelayResult> = nodes.mapIndexed { index, node ->
        val member = members["node-$index"]
        when {
            member == null -> RayDelayResult(node.fingerprint, error = UiText.get(R.string.ui_net_dannyh_93b69b))
            member.averageMs > 0 -> RayDelayResult(node.fingerprint, latencyMs = member.averageMs)
            member.error.isNotBlank() -> RayDelayResult(node.fingerprint, error = member.error)
            member.samples > 0 || member.state.isNotBlank() -> RayDelayResult(node.fingerprint, error = UiText.get(R.string.ui_net_otveta))
            else -> RayDelayResult(node.fingerprint, error = UiText.get(R.string.ui_net_dannyh_93b69b))
        }
    }

    private fun nextPort(): Int = ServerSocket(0).use { it.localPort }

    fun testBatch(
        context: Context,
        nodes: List<XrayNode>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<RayDelayResult> {
        val targets = XrayConfigBuilder.selectNodes(nodes).take(MAX_BATCH_NODES)
        if (targets.isEmpty()) return emptyList()
        val binary = File(context.applicationInfo.nativeLibraryDir, "libframecraft_xray.so")
        if (!binary.isFile) return targets.map { RayDelayResult(it.fingerprint, error = UiText.get(R.string.ui_modul_ray_ne_nayden)) }
        val socksPort = nextPort()
        val user = UUID.randomUUID().toString()
        val pass = UUID.randomUUID().toString()
        val generated = XrayConfigBuilder.build(
            nodes = targets,
            probeUrl = RayDelayTest.PROBE_URL,
            socksPort = socksPort,
            username = user,
            password = pass,
            allocatePort = { _, _ -> nextPort() },
            options = RayBuildOptions(
                engine = RayConfig.ENGINE_AUTO,
                balancer = RayConfig.BALANCER_AUTO,
                autoExpected = targets.size.coerceIn(1, 10),
                autoToleranceMs = 300,
                autoIntervalSec = 60,
            ),
        ).getOrNull() ?: return targets.map { RayDelayResult(it.fingerprint, error = UiText.get(R.string.ui_konfig_ne_sobran)) }
        val dir = File(context.noBackupFilesDir, "xray/test-${System.nanoTime()}")
        if (!dir.mkdirs() && !dir.isDirectory) return targets.map { RayDelayResult(it.fingerprint, error = UiText.get(R.string.ui_net_kataloga_testa)) }
        dir.setReadable(false, false)
        dir.setWritable(false, false)
        dir.setExecutable(false, false)
        dir.setReadable(true, true)
        dir.setWritable(true, true)
        dir.setExecutable(true, true)
        val singing = File(dir, "singbox.json").also { it.writeText(generated.singBoxJson, Charsets.UTF_8) }
        val xrayFile = generated.xrayJson?.let { content -> File(dir, "xray.json").also { it.writeText(content, Charsets.UTF_8) } }
        val platformFile = File(dir, "platform.json")
        XrayPlatformSnapshot.write(context, platformFile)
        val command = ArrayList<String>()
        command += binary.absolutePath
        command += listOf("--singbox-file", singing.absolutePath, "--data-dir", dir.absolutePath)
        if (xrayFile != null) command += listOf("--xray-file", xrayFile.absolutePath)
        val dns = XrayRuntime.systemDnsServers(context)
        if (dns.isNotEmpty()) command += listOf("--dns-server", dns.joinToString(","))
        if (platformFile.exists()) command += listOf("--platform-file", platformFile.absolutePath)
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.directory(binary.parentFile)
        builder.environment()["HOME"] = dir.absolutePath
        val process = runCatching { builder.start() }.getOrNull()
            ?: return targets.map { RayDelayResult(it.fingerprint, error = UiText.get(R.string.ui_yadro_ne_zapustilos)) }
        val members = ConcurrentHashMap<String, RayBatchMember>()
        val lastLine = AtomicReference("")
        val reader = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream)).use { input ->
                    while (true) {
                        val line = input.readLine() ?: break
                        val trimmed = line.trim()
                        when {
                            trimmed.startsWith("XRAY_MEMBER|") -> parseMemberLine(trimmed)?.let { member ->
                                if (member.tag.isNotBlank()) {
                                    members[member.tag] = member
                                }
                            }
                            trimmed.isNotEmpty() -> {
                                lastLine.set(XrayLogRedactor.redact(trimmed).take(160))
                            }
                        }
                    }
                }
            }
        }.apply { isDaemon = true; name = "framecraft-ray-batch"; start() }
        val ready = SocksProbe.waitReady(generated.socksPort, generated.username, generated.password, 8_000L) {
            process.isAlive
        }
        if (!ready) {
            val reason = lastLine.get().ifBlank { UiText.get(R.string.ui_yadro_ne_zapustilos) }
            runCatching { reader.interrupt() }
            runCatching { process.destroy() }
            if (!runCatching { process.waitFor(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                runCatching { process.destroyForcibly() }
            }
            runCatching { dir.deleteRecursively() }
            return targets.map { RayDelayResult(it.fingerprint, error = reason) }
        }
        val waitUntil = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < waitUntil) {
            if (members.values.any { it.averageMs > 0 || it.samples > 0 || it.error.isNotBlank() }) {
                val resolved = (0 until targets.size).count { index ->
                    val m = members["node-$index"]
                    m != null && (m.averageMs > 0 || m.error.isNotBlank() || m.samples > 0)
                }
                if (resolved >= targets.size) break
            }
            if (!process.isAlive) break
            runCatching { Thread.sleep(250L) }
        }
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(500, TimeUnit.MILLISECONDS) }
        }
        runCatching { reader.interrupt() }
        runCatching { dir.deleteRecursively() }
        return toResults(targets, members)
    }
}
