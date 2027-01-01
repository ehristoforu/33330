package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

object MozillaEngine {
    data class Launch(
        val process: Process,
        val socksPort: Int,
        val apiPort: Int,
        val apiToken: String,
        val workDir: File,
    )

    fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libframecraft_mozilla.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun reservePort(): Int = ServerSocket(0).use { it.localPort }

    fun reservePorts(): Pair<Int, Int> {
        var first = reservePort()
        var second = reservePort()
        while (second == first) second = reservePort()
        if (first > second) {
            val tmp = first
            first = second
            second = tmp
        }
        return first to second
    }

    fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    fun buildArgs(
        dataDir: File,
        socksPort: Int,
        apiPort: Int,
    ): List<String> = listOf(
        "-data-dir", dataDir.absolutePath,
        "-listen", "127.0.0.1:$socksPort",
        "-api", "127.0.0.1:$apiPort",
    )

    fun start(
        context: Context,
        socksPort: Int,
        apiPort: Int,
        apiToken: String,
        onLine: (String) -> Unit,
    ): Result<Launch> = runCatching {
        val bin = binary(context)
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_guardian_ne_ustanovlen))
        val appContext = context.applicationContext ?: context
        val dir = File(appContext.filesDir, "mozilla").apply { mkdirs() }
        val args = buildArgs(dir, socksPort, apiPort)
        val command = listOf(bin.absolutePath) + args
        val builder = ProcessBuilder(command)
            .directory(dir)
            .redirectErrorStream(true)
        builder.environment()["HOME"] = dir.absolutePath
        builder.environment()["TMPDIR"] = appContext.cacheDir.absolutePath
        builder.environment()["FRAMECRAFT_MOZILLA_API_TOKEN"] = apiToken
        val process = builder.start()
        thread(name = "framecraft-mozilla-log", isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) onLine(line)
                    }
                }
            }
        }
        Launch(process, socksPort, apiPort, apiToken, dir)
    }

    fun socksReady(port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 400)
            socket.soTimeout = 600
            val out = socket.getOutputStream()
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    }.getOrDefault(false)

    fun stop(launch: Launch?) {
        val process = launch?.process ?: return
        runCatching {
            process.destroy()
            if (!process.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }
    }
}
