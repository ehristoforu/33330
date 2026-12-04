package dev.unitt.app.tunnel

import android.content.Context
import android.provider.Settings
import dev.unitt.app.data.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

data class CoreState(
    val running: Boolean = false,
    val connected: Boolean = false,
    val ip: String = "",
    val dns: String = "",
    val mtu: Int = 1280,
    val error: String = "",
)

/** Runs the Go data plane as an executable from nativeLibraryDir. */
object CoreController {
    private var process: Process? = null
    private val stopped = AtomicBoolean(true)
    private val _state = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> = _state
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs

    fun log(line: String) {
        val next = (_logs.value + line).takeLast(500)
        _logs.value = next
    }

    fun start(ctx: Context, p: Profile, listenPort: Int, onConf: (String, String, Int) -> Unit) {
        stop()
        stopped.set(false)
        _state.value = CoreState(running = true)
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libunitt.so")
        if (!bin.exists()) {
            _state.value = CoreState(error = "libunitt.so not found. Build the core first.")
            return
        }
        val deviceId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "android"
        val args = mutableListOf(
            bin.absolutePath,
            "-mode", "raw",
            "-listen", "127.0.0.1:$listenPort",
            "-carrier", p.carrier,
            "-provider", p.provider,
            "-auth-mode", p.authMode,
            "-server", "${p.server.host}:${p.server.port}",
            "-invite", p.invite,
            "-obfs", p.obfs,
            "-workers", p.workers.toString(),
            "-transport", p.transport,
            "-device-id", deviceId,
            "-password-stdin",
            "-log-level", "info",
        )
        if (p.vkAccessToken.isNotBlank()) args += listOf("-vk-token", p.vkAccessToken)
        if (p.maxToken.isNotBlank()) args += listOf("-max-token", p.maxToken)
        if (p.maxToken.isNotBlank()) args += listOf("-max-group", p.invite)
        if (p.jitsiRoom.isNotBlank()) args += listOf("-jitsi-room", p.jitsiRoom)
        if (p.s3.endpoint.isNotBlank()) {
            args += listOf(
                "-s3-endpoint", p.s3.endpoint,
                "-s3-region", p.s3.region,
                "-s3-bucket", p.s3.bucket,
                "-s3-prefix", p.s3.prefix,
                "-s3-access", p.s3.accessKey,
                "-s3-secret", p.s3.secretKey,
            )
        }
        if (p.room.url.isNotBlank()) {
            args += listOf("-room-url", p.room.url)
            if (p.room.roomId.isNotBlank()) args += listOf("-room-id", p.room.roomId)
            if (p.room.token.isNotBlank()) args += listOf("-room-token", p.room.token)
        }
        val pb = ProcessBuilder(args)
        pb.redirectErrorStream(true)
        pb.environment()["HOME"] = ctx.filesDir.absolutePath
        val proc = runCatching { pb.start() }.getOrElse {
            _state.value = CoreState(error = "cannot start core: ${it.message}")
            return
        }
        process = proc
        runCatching {
            proc.outputStream.bufferedWriter().use { w ->
                w.write(p.server.password)
                w.write("\n")
                w.flush()
            }
        }
        Thread {
            val reader = BufferedReader(InputStreamReader(proc.inputStream))
            try {
                while (!stopped.get()) {
                    val line = reader.readLine() ?: break
                    log(line)
                    when {
                        line.startsWith("CONF|") -> {
                            val parts = line.split("|")
                            if (parts.size >= 4) {
                                val ip = parts[1]
                                val dns = parts[2]
                                val mtu = parts[3].toIntOrNull() ?: 1280
                                _state.value = CoreState(running = true, connected = true, ip = ip, dns = dns, mtu = mtu)
                                onConf(ip, dns, mtu)
                            }
                        }
                        line.startsWith("DENIED:") || line.startsWith("connect:") || line.contains("FATAL") -> {
                            _state.value = _state.value.copy(error = line)
                        }
                    }
                }
            } catch (_: Exception) {
            }
            if (!stopped.get()) {
                _state.value = _state.value.copy(running = false, connected = false, error = _state.value.error.ifBlank { "core exited" })
            }
        }.start()
    }

    fun stop() {
        stopped.set(true)
        process?.destroy()
        process = null
        _state.value = CoreState()
    }

    fun isRunning(): Boolean = process?.isAlive == true
}
