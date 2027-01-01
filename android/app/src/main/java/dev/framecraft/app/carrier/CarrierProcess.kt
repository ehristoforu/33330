package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

class CarrierProcess private constructor(
    private val process: Process,
    private val configFile: File,
    val kind: CarrierKind,
    private val turnAccount: TurnAccountHelper? = null,
) {
    @Volatile var lastError: String = ""
        private set

    @Volatile var fatalReason: String = ""
        private set

    fun isAlive(): Boolean = process.isAlive

    fun turnAccountLostReason(): String? = turnAccount?.lostReason()

    fun stop() {
        runCatching { turnAccount?.close() }
        runCatching { process.destroy() }
        val exited = runCatching { process.waitFor(800, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!exited) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(300, TimeUnit.MILLISECONDS) }
        }
        runCatching { configFile.parentFile?.deleteRecursively() }
    }

    companion object {
        fun start(
            binary: File,
            kind: CarrierKind,
            configJson: String,
            sessionDir: File,
            onLog: (String) -> Unit = {},
            launch: (ProcessBuilder) -> Process = { it.start() },
        ): Result<CarrierProcess> = runCatching {
            require(configJson.toByteArray(Charsets.UTF_8).size <= 65_536) { UiText.get(R.string.ui_konfig_carrier_bolshe_64_kb) }
            require(sessionDir.mkdirs() || sessionDir.isDirectory) { UiText.get(R.string.ui_ne_udalos_sozdat_katalog_konfiguratsii) }
            val configFile = File(sessionDir, "config.json")
            configFile.writeText(configJson, Charsets.UTF_8)
            runCatching {
                configFile.setReadable(false, false)
                configFile.setWritable(false, false)
                configFile.setReadable(true, true)
                configFile.setWritable(true, true)
            }
            val configObject = runCatching { JSONObject(configJson) }.getOrDefault(JSONObject())
            var accountHelper: TurnAccountHelper? = null
            var joreyLinkFile: File? = null
            try {
                val launchConfig = if (kind == CarrierKind.WDTTPLUS) configObject else null
                val command = when {
                    kind == CarrierKind.JOREY -> {
                        val link = configObject.optString("link")
                        require(link.startsWith("jorey://")) { UiText.get(R.string.ui_jorey_nekorrektnaya_ssylka) }
                        val linkFile = File(sessionDir, "jorey.link")
                        linkFile.writeText(link.trim() + "\n", Charsets.UTF_8)
                        runCatching {
                            linkFile.setReadable(false, false)
                            linkFile.setWritable(false, false)
                            linkFile.setReadable(true, true)
                        }
                        joreyLinkFile = linkFile
                        val socksPort = configObject.optInt("socks_port")
                        val udpPort = configObject.optInt("udp_port")
                        listOf(
                            binary.absolutePath, "client-config", linkFile.absolutePath,
                            "--socks", "127.0.0.1:$socksPort",
                            "--kcp", "127.0.0.1:$udpPort",
                        )
                    }
                    launchConfig != null -> {
                        val args = launchConfig.optJSONArray("args")
                        val flags = if (args != null) (0 until args.length()).map { args.optString(it) } else emptyList()
                        listOf(binary.absolutePath) + flags
                    }
                    kind.configFlag.isNotBlank() -> listOf(binary.absolutePath, kind.configFlag, configFile.absolutePath)
                    else -> listOf(binary.absolutePath)
                }
                val builder = ProcessBuilder(command).redirectErrorStream(true)
                if (launchConfig != null || kind == CarrierKind.JOREY) {
                    builder.directory(sessionDir)
                    builder.environment()["LD_LIBRARY_PATH"] = binary.parentFile.absolutePath
                } else {
                    builder.directory(binary.parentFile)
                }
                builder.environment()["HOME"] = sessionDir.absolutePath
                if (launchConfig != null && launchConfig.optJSONObject("turn_account") != null) {
                    val helperBinary = File(binary.parentFile, "libqwdtt.so")
                    accountHelper = TurnAccountHelper.start(
                        binary = helperBinary,
                        configFile = configFile,
                        timeoutMs = 45_000L,
                        onLog = { line -> onLog(NativeCarrierRegistry.redact(line)) },
                    ).getOrThrow()
                    accountHelper.applyEnvironment(builder.environment())
                }
                val process = launch(builder)
                val cp = CarrierProcess(process, configFile, kind, accountHelper)
                accountHelper = null
                if (launchConfig != null) {
                    runCatching {
                        val start = launchConfig.optJSONObject("start")?.toString().orEmpty()
                        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
                            .encodeToString(start.toByteArray(Charsets.UTF_8))
                        val line = "START_CONFIG|$payload\n"
                        process.outputStream.write(line.toByteArray(Charsets.UTF_8))
                        process.outputStream.flush()
                    }.onFailure { cp.lastError = "stdin: ${it.message}" }
                }
                Thread({
                    runCatching {
                        process.inputStream.bufferedReader().forEachLine { line ->
                            val clean = NativeCarrierRegistry.redact(CarrierOutput.clean(line))
                            if (clean.isBlank()) return@forEachLine
                            if (kind == CarrierKind.QWDTT && NativeCarrierRegistry.isNoisyLog(clean)) return@forEachLine
                            if (CarrierOutput.isFatal(clean)) {
                                cp.fatalReason = CarrierOutput.readable(clean).takeLast(200)
                                cp.lastError = cp.fatalReason
                            } else if (CarrierOutput.isError(clean)) {
                                cp.lastError = CarrierOutput.readable(clean).takeLast(200)
                            }
                            onLog(clean)
                        }
                    }
                }, "carrier-${kind.protocol}-log").apply { isDaemon = true }.start()
                cp
            } catch (error: Throwable) {
                runCatching { accountHelper?.close() }
                runCatching { joreyLinkFile?.delete() }
                throw error
            }
        }
    }
}

object SocksProbe {
    fun waitReady(
        port: Int,
        username: String = "",
        password: String = "",
        timeoutMs: Long,
        alive: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!alive()) return false
            if (handshake(port, username, password)) return true
            Thread.sleep(150)
        }
        return false
    }

    fun handshake(port: Int, username: String, password: String, timeoutMs: Int = 400): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val inp = DataInputStream(s.getInputStream())
            val hasCreds = username.isNotEmpty() || password.isNotEmpty()
            if (!hasCreds) {
                out.write(byteArrayOf(5, 1, 0)); out.flush()
                val greet = ByteArray(2)
                inp.readFully(greet)
                return@runCatching greet[0].toInt() == 5 && greet[1].toInt() == 0
            }
            out.write(byteArrayOf(5, 1, 2)); out.flush()
            val greet = ByteArray(2)
            inp.readFully(greet)
            if (greet[0].toInt() != 5 || greet[1].toInt() != 2) return@runCatching false
            val u = username.toByteArray(Charsets.UTF_8)
            val p = password.toByteArray(Charsets.UTF_8)
            if (u.isEmpty() || u.size > 255 || p.isEmpty() || p.size > 255) return@runCatching false
            out.write(1)
            out.write(u.size); out.write(u)
            out.write(p.size); out.write(p)
            out.flush()
            val auth = ByteArray(2)
            inp.readFully(auth)
            auth[0].toInt() == 1 && auth[1].toInt() == 0
        }
    }.getOrDefault(false)
}
