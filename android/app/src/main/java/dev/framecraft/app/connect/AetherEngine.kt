package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.AppSettings
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

object AetherEngine {
    data class Launch(
        val process: Process,
        val socksPort: Int,
        val workDir: File,
    )

    fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libaether.so")

    fun available(context: Context): Boolean = binary(context).isFile

    fun reservePort(): Int = ServerSocket(0).use { it.localPort }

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

    fun buildArgs(settings: AppSettings, socksPort: Int, workDir: File): List<String> {
        val protocol = BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol)
        val args = mutableListOf(
            "--bind", "127.0.0.1:$socksPort",
            "--protocol", protocol,
            "--scan", BaseModeCatalog.normalizeAetherScan(settings.aetherScan),
            "--config", File(workDir, "aether.toml").absolutePath,
            "--no-quick-reconnect",
            "-4",
        )
        val location = BaseExitPolicy.spec(settings.baseExitCountries, settings.baseExitCountriesExclude)
        if (location.isNotBlank()) {
            args += listOf(
                "--exit-loc", location,
                "--exit-loc-secs", BaseExitPolicy.normalizeCheckSeconds(settings.baseExitCheckSeconds).toString(),
            )
        }
        if (protocol == "gool" || protocol == "mim") {
            val nat64 = BaseModeCatalog.normalizeAetherNat64(settings.aetherNat64)
            if (nat64 != "off") args += listOf("--nat64", nat64)
        }
        args += if (settings.masqueTransport == "http2") "--h2" else "--h3"
        return args
    }

    fun start(
        context: Context,
        settings: AppSettings,
        socksPort: Int,
        onLine: (String) -> Unit,
    ): Result<Launch> = runCatching {
        val bin = binary(context)
        if (!bin.isFile) error(UiText.get(R.string.ui_modul_aether_ne_ustanovlen))
        val appContext = context.applicationContext ?: context
        val dir = File(appContext.filesDir, "aether").apply { mkdirs() }
        val args = buildArgs(settings, socksPort, dir)
        val command = listOf(bin.absolutePath) + args
        val builder = ProcessBuilder(command)
            .directory(dir)
            .redirectErrorStream(true)
        builder.environment()["HOME"] = dir.absolutePath
        builder.environment()["TMPDIR"] = appContext.cacheDir.absolutePath
        builder.environment()["AETHER_QUICK_RECONNECT"] = "0"
        val process = builder.start()
        thread(name = "framecraft-aether-log", isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) onLine(line)
                    }
                }
            }
        }
        Launch(process, socksPort, dir)
    }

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
