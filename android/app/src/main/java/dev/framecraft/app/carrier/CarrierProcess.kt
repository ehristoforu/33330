package dev.framecraft.app.carrier

import java.io.DataInputStream
import java.io.File
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

class CarrierProcess private constructor(
    private val process: Process,
    private val configFile: File,
    val kind: CarrierKind,
) {
    @Volatile var lastError: String = ""
        private set

    fun isAlive(): Boolean = process.isAlive

    fun stop() {
        runCatching { process.destroy() }
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            runCatching { process.destroyForcibly() }
        }
        configFile.parentFile?.deleteRecursively()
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
            require(configJson.toByteArray(Charsets.UTF_8).size <= 65_536) { "Конфиг carrier больше 64 КБ" }
            require(sessionDir.mkdirs() || sessionDir.isDirectory) { "Не удалось создать каталог конфигурации" }
            val configFile = File(sessionDir, "config.json")
            configFile.writeText(configJson, Charsets.UTF_8)
            runCatching {
                configFile.setReadable(false, false)
                configFile.setWritable(false, false)
                configFile.setReadable(true, true)
                configFile.setWritable(true, true)
            }
            val command = when {
                kind == CarrierKind.WDTTPLUS -> listOf(binary.absolutePath)
                kind.configFlag.isNotBlank() -> listOf(binary.absolutePath, kind.configFlag, configFile.absolutePath)
                else -> listOf(binary.absolutePath)
            }
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.environment()["HOME"] = sessionDir.absolutePath
            val process = builder.start()
            val cp = CarrierProcess(process, configFile, kind)
            if (kind == CarrierKind.WDTTPLUS) {
                runCatching {
                    val start = org.json.JSONObject(configJson).optJSONObject("start")?.toString().orEmpty()
                    OutputStreamWriter(process.outputStream, Charsets.UTF_8).use { it.write(start); it.write("\n") }
                }.onFailure { cp.lastError = "stdin: ${it.message}" }
            }
            Thread({
                runCatching {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        val clean = NativeCarrierRegistry.redact(line)
                        cp.lastError = clean.takeLast(300)
                        onLog(clean)
                    }
                }
            }, "carrier-${kind.protocol}-log").apply { isDaemon = true }.start()
            cp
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
