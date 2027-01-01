package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class XrayLaunch(
    private val process: Process,
    val dir: File,
    val socksPort: Int,
    val username: String,
    val password: String,
    private val errorRef: java.util.concurrent.atomic.AtomicReference<String>,
    private val platformWatcher: XrayPlatformWatcher? = null,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    val lastError: String get() = errorRef.get()

    fun isAlive(): Boolean = !closed.get() && process.isAlive

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { platformWatcher?.close() }
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(600, TimeUnit.MILLISECONDS) }
        }
        runCatching { dir.deleteRecursively() }
    }
}

object XrayRunner {
    @Volatile
    private var active: XrayLaunch? = null

    fun isRunning(): Boolean = active?.isAlive() == true

    fun activePort(): Int = active?.takeIf { it.isAlive() }?.socksPort ?: 0

    fun activeCredentials(): Pair<String, String>? =
        active?.takeIf { it.isAlive() }?.let { it.username to it.password }

    @Synchronized
    fun stop() {
        active?.close()
        active = null
        RayMonitor.reset()
    }

    fun start(
        context: Context,
        config: XrayGeneratedConfig,
        dnsServers: List<String> = emptyList(),
        onLog: (String) -> Unit = {},
        onBalancer: (alive: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<XrayLaunch> {
        var watcher: XrayPlatformWatcher? = null
        return runCatching {
            stop()
            val binary = File(context.applicationInfo.nativeLibraryDir, "libframecraft_xray.so")
            require(binary.exists()) { UiText.get(R.string.ui_modul_ray_ne_nayden) }
            val dir = File(context.noBackupFilesDir, "xray/run-${System.nanoTime()}")
            require(dir.mkdirs() || dir.isDirectory) { UiText.get(R.string.ui_ne_udalos_sozdat_katalog_ray) }
            runCatching { dir.setReadable(false, false); dir.setWritable(false, false); dir.setExecutable(false, false); dir.setReadable(true, true); dir.setWritable(true, true); dir.setExecutable(true, true) }
            val singBoxFile = File(dir, "singbox.json")
            singBoxFile.writeText(config.singBoxJson, Charsets.UTF_8)
            runCatching { singBoxFile.setReadable(false, false); singBoxFile.setWritable(false, false); singBoxFile.setReadable(true, true); singBoxFile.setWritable(true, true) }
            val xrayFile = config.xrayJson?.let { content ->
                File(dir, "xray.json").also { file ->
                    file.writeText(content, Charsets.UTF_8)
                    runCatching { file.setReadable(false, false); file.setWritable(false, false); file.setReadable(true, true); file.setWritable(true, true) }
                }
            }
            val platformFile = File(dir, "platform.json")
            watcher = XrayPlatformWatcher.start(context, platformFile)
            if (watcher == null) XrayPlatformSnapshot.write(context, platformFile)
            val command = ArrayList<String>()
            command += binary.absolutePath
            command += listOf("--singbox-file", singBoxFile.absolutePath, "--data-dir", dir.absolutePath)
            if (xrayFile != null) command += listOf("--xray-file", xrayFile.absolutePath)
            if (dnsServers.isNotEmpty()) command += listOf("--dns-server", dnsServers.joinToString(","))
            if (platformFile.exists()) command += listOf("--platform-file", platformFile.absolutePath)
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.directory(binary.parentFile)
            builder.environment()["HOME"] = dir.absolutePath
            val process = builder.start()
            val errorRef = java.util.concurrent.atomic.AtomicReference("")
            val launch = XrayLaunch(process, dir, config.socksPort, config.username, config.password, errorRef, watcher)
            thread(name = "framecraft-xray-log", isDaemon = true) {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            handleLine(line, errorRef, onLog, onBalancer)
                        }
                    }
                }
                if (process.isAlive) {
                    runCatching { process.waitFor(200, TimeUnit.MILLISECONDS) }
                }
                if (errorRef.get().isBlank()) errorRef.set(UiText.get(R.string.ui_yadro_ray_ostanovilos))
            }
            active = launch
            launch
        }.onFailure {
            runCatching { watcher?.close() }
            runCatching { dirCleanup(context) }
            onLog(UiText.get(R.string.ui_oshibka_zapuska_44a389))
        }
    }

    private fun dirCleanup(context: Context) {
        File(context.noBackupFilesDir, "xray").listFiles()?.forEach { file ->
            if (file.isDirectory && file.name.startsWith("run-")) file.deleteRecursively()
        }
    }

    private fun handleLine(
        line: String,
        errorRef: java.util.concurrent.atomic.AtomicReference<String>,
        onLog: (String) -> Unit,
        onBalancer: (Int, Int) -> Unit,
    ) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.startsWith("XRAY_BALANCER|")) {
            val alive = Regex("""alive=(\d+)""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val total = Regex("""total=(\d+)""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            RayMonitor.onBalancer(alive, total)
            onBalancer(alive, total)
            return
        }
        if (trimmed.startsWith("XRAY_MEMBER|")) {
            val fields = trimmed.removePrefix("XRAY_MEMBER|").split('|').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
            }.toMap()
            val tag = fields["tag"].orEmpty()
            if (tag.isNotBlank()) {
                RayMonitor.onMember(
                    RayMemberState(
                        tag = tag,
                        state = fields["state"].orEmpty(),
                        averageMs = fields["avg"]?.toIntOrNull() ?: 0,
                        selected = fields["sel"] == "1",
                        samples = fields["samples"]?.toIntOrNull() ?: 0,
                        error = fields["error"].orEmpty(),
                    ),
                )
            }
            return
        }
        if (trimmed.startsWith("XRAY_CORE|")) {
            onLog(UiText.get(R.string.ui_yadro_zapuscheno))
            return
        }
        if (trimmed.startsWith("XRAY|")) {
            val parts = trimmed.split('|', limit = 3)
            val message = parts.getOrNull(2).orEmpty()
            val redacted = XrayLogRedactor.redact(message)
            if (redacted.isNotEmpty()) {
                if (errorRef.get().isBlank() && (message.contains("error", true) || message.contains("fail", true) || message.contains("FATAL", true))) {
                    errorRef.set(redacted)
                }
                onLog(redacted)
            }
            return
        }
        val safe = XrayLogRedactor.safeEngineLine(trimmed) ?: return
        onLog(safe)
    }
}
