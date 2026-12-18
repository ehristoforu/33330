package dev.framecraft.app.carrier

import android.content.Context
import android.net.LocalServerSocket
import android.os.ParcelFileDescriptor
import dev.framecraft.app.data.Profile
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class TotsLaunch(
    val link: String,
    val args: List<String>,
    val env: Map<String, String>,
    val virtualIp: String,
    val mtu: Int,
)

class TotsSession(
    private val process: Process,
    private val server: LocalServerSocket?,
    private val sessionDir: File,
    private val lastErrorRef: AtomicReference<String>,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    val lastError: String get() = lastErrorRef.get()

    fun isAlive(): Boolean = !closed.get() && process.isAlive

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server?.close() }
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
        }
        runCatching { sessionDir.deleteRecursively() }
    }
}

object TotsRunner {
    private val providers = setOf(
        "vk", "jazz", "ya-docs", "mail-docs", "cups", "max", "telemost",
        "wb-chat", "vk-workspace", "mine-turns", "dion",
    )
    private val virtualIpKeys = listOf(
        "virtual_ip", "virtualIp", "virtual_ipv4", "virtualIpv4",
        "tun_ip", "tunIp", "vpn_ip", "vpnIp", "client_ip", "clientIp",
    )
    @Volatile private var active: TotsSession? = null

    fun isRunning(): Boolean = active?.isAlive() == true

    fun currentError(): String = active?.lastError.orEmpty()

    @Synchronized
    fun stop() {
        active?.close()
        active = null
    }

    fun launchConfig(profile: Profile, baseDir: File): TotsLaunch {
        val wrapper = NativeSchema.initialConfig(profile)
        val rawConfig = wrapper.optJSONObject("config")
            ?: error("ToTS: импортируйте ссылку tots://")
        val cfg = JSONObject(rawConfig.toString())
        require(cfg.optInt("version", 1) == 1) { "ToTS: неподдерживаемая версия конфигурации" }
        val peer = cfg.optString("peer").trim()
        require(peer.isNotBlank()) { "ToTS: не задан сервер" }
        val webrtcPort = cfg.optInt("webrtc_port", 0)
        val turnPort = cfg.optInt("turn_port", 0)
        require(webrtcPort in 1..65535) { "ToTS: неверный порт WebRTC" }
        require(turnPort in 1..65535) { "ToTS: неверный порт TURN" }
        val password = cfg.optString("password")
        require(password.length >= 8) { "ToTS: пароль должен быть не короче 8 символов" }
        val deviceId = cfg.optString("device_id").trim()
        val uuid = runCatching { UUID.fromString(deviceId) }.getOrNull()
            ?: error("ToTS: неверный ID устройства")
        val provider = cfg.optString("provider", "vk").trim().lowercase()
        require(provider in providers) { "ToTS: неизвестный провайдер" }
        val providerData = cfg.optJSONObject("provider_data")
            ?: error("ToTS: данные провайдеров должны быть JSON-объектом")
        require(providerData.has(provider)) { "ToTS: провайдер $provider не настроен в данных провайдеров" }
        val mtu = profile.mtu.coerceIn(576, 1400)
        val canonical = JSONObject()
            .put("version", 1)
            .put("peer", peer)
            .put("webrtc_port", webrtcPort)
            .put("turn_port", turnPort)
            .put("password", password)
            .put("device_id", uuid.toString())
            .put("provider", provider)
            .put("provider_data", providerData)
            .put("mtu", mtu)
        val link = "tots://" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(canonical.toString().toByteArray(Charsets.UTF_8))
        val workers = wrapper.optInt("workers", profile.workers).takeIf { it in 1..256 } ?: 1
        val args = mutableListOf("--config", link, "--n", workers.toString(), "--mtu", mtu.toString())
        if (wrapper.optBoolean("relay_only", false)) args += "--relay-only"
        val weights = wrapper.opt("workers_percent")
        val weightsText = when (weights) {
            is JSONObject -> if (weights.length() > 0) weights.toString() else ""
            is String -> weights.trim().takeIf { it.isNotEmpty() && it != "{}" }.orEmpty()
            else -> ""
        }
        if (weightsText.isNotEmpty()) {
            val parsed = runCatching { JSONObject(weightsText) }.getOrNull()
            require(parsed != null && parsed.length() > 0) { "ToTS: неверный JSON процентов потоков" }
            args += listOf("--workers_percent", parsed.toString())
        }
        val egress = wrapper.optString("egress_interface").trim()
        if (egress.isNotEmpty()) args += listOf("--egress-interface", egress)
        if (wrapper.optBoolean("no_egress_pinning", false)) args += "--no-egress-pinning"
        val env = LinkedHashMap<String, String>()
        val roots = wrapper.optJSONObject("env_files")
        fun envPath(key: String, defaultName: String): String {
            val value = roots?.optString(key).orEmpty().trim().ifBlank { wrapper.optString(key).trim() }
                .ifBlank { defaultName }
            return File(baseDir, value).absolutePath
        }
        env["TOTS_WB_CHAT_SESSION_FILE"] = envPath("wb_session_file", "session.wb-session")
        env["TOTS_MAX_TURN_FILE"] = envPath("max_turn_file", "max-turn.json")
        env["TOTS_DION_SESSION_FILE"] = envPath("dion_session_file", "dion-session.json")
        env["TOTS_DION_TURN_FILE"] = envPath("dion_turn_file", "dion-turn.json")
        val virtualIp = virtualIpFrom(cfg) ?: virtualIpFor(uuid)
        return TotsLaunch(link, args, env, virtualIp, mtu)
    }

    private fun virtualIpFrom(cfg: JSONObject): String? {
        for (key in virtualIpKeys) {
            val raw = cfg.optString(key).trim().substringBefore('/').trim()
            val parts = raw.split('.')
            if (parts.size == 4 && parts.all { part ->
                    part.isNotEmpty() && part.all(Char::isDigit) &&
                        part.toIntOrNull()?.let { it in 0..255 } == true
                }
            ) return raw
        }
        return null
    }

    private fun virtualIpFor(uuid: UUID): String {
        val raw = ByteBuffer.allocate(16).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        val a = 1 + ((digest[0].toInt() and 0xff) % 253)
        val b = 1 + ((digest[1].toInt() and 0xff) % 253)
        return "10.77.$a.$b"
    }

    @Synchronized
    fun start(
        context: Context,
        profile: Profile,
        tun: ParcelFileDescriptor,
        onLog: (String) -> Unit,
    ): Result<TotsSession> = runCatching {
        stop()
        val binary = NativeCarrierRegistry.executable(context, CarrierKind.TOTS)
            ?: error("ToTS: библиотека libtots.so не найдена")
        val baseDir = File(context.noBackupFilesDir, "tots")
        val launch = launchConfig(profile, baseDir)
        require(baseDir.mkdirs() || baseDir.isDirectory) { "ToTS: не удалось создать каталог" }
        val sessionDir = File(baseDir, "session-${System.currentTimeMillis()}")
        require(sessionDir.mkdirs() || sessionDir.isDirectory) { "ToTS: не удалось создать сеанс" }
        val socketName = "framecraft-tots-" + UUID.randomUUID().toString().replace("-", "").take(16)
        val server = runCatching { LocalServerSocket(socketName) }.getOrElse {
            sessionDir.deleteRecursively()
            throw IllegalStateException("ToTS: не удалось открыть сокет передачи TUN: ${it.message}")
        }
        val command = listOf(binary.absolutePath) + launch.args + listOf("--tun-fd-socket", socketName)
        val builder = ProcessBuilder(command)
            .directory(sessionDir)
            .redirectErrorStream(true)
        builder.environment()["HOME"] = sessionDir.absolutePath
        builder.environment()["LD_LIBRARY_PATH"] = binary.parentFile?.absolutePath.orEmpty()
        for ((key, value) in launch.env) builder.environment()[key] = value
        val process = try {
            builder.start()
        } catch (error: Throwable) {
            runCatching { server.close() }
            sessionDir.deleteRecursively()
            throw IllegalStateException("ToTS: не удалось запустить ядро: ${error.message}")
        }
        val lastError = AtomicReference("")
        val ready = CountDownLatch(1)
        val failed = AtomicReference<String?>(null)
        fun finishFailure(reason: String) {
            if (failed.compareAndSet(null, reason)) {
                lastError.set(reason)
                ready.countDown()
            }
        }
        val handoffDone = CountDownLatch(1)
        val handoffError = AtomicReference<String?>(null)
        val handoffThread = Thread({
            try {
                server.accept().use { socket ->
                    val uid = runCatching { socket.peerCredentials.uid }.getOrNull()
                    if (uid != null && uid != android.os.Process.myUid()) {
                        throw SecurityException("ToTS: неожиданный владелец сокета TUN")
                    }
                    socket.setFileDescriptorsForSend(arrayOf(tun.fileDescriptor))
                    socket.outputStream.write(1)
                    socket.outputStream.flush()
                }
            } catch (error: Throwable) {
                handoffError.set(error.message ?: "ошибка передачи TUN")
            } finally {
                handoffDone.countDown()
            }
        }, "framecraft-tots-handoff").apply {
            isDaemon = true
            start()
        }
        val logThread = Thread({
            var tail = ""
            try {
                process.inputStream.bufferedReader().forEachLine { raw ->
                    val line = NativeCarrierRegistry.redact(raw)
                    if (line.isNotBlank()) {
                        tail = line.takeLast(300)
                        onLog(line)
                    }
                    val plain = line.replace(Regex("\u001B\\[[0-?]*[ -/]*[@-~]"), "")
                    if (plain.contains("ToTS Android TUN connected", ignoreCase = true)) ready.countDown()
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { server.close() }
                val code = runCatching { process.exitValue() }.getOrDefault(-1)
                if (code != 0 || !ready.await(0, TimeUnit.MILLISECONDS)) {
                    finishFailure(if (tail.isNotBlank()) tail else "ToTS завершился с кодом $code")
                }
                ready.countDown()
            }
        }, "framecraft-tots-log").apply {
            isDaemon = true
            start()
        }
        try {
            if (!handoffDone.await(15, TimeUnit.SECONDS)) {
                throw IllegalStateException("ToTS: ядро не запросило TUN вовремя")
            }
            handoffError.get()?.let { throw IllegalStateException("ToTS: $it") }
            if (!ready.await(45, TimeUnit.SECONDS)) {
                throw IllegalStateException("ToTS: туннель не подтвердил готовность")
            }
            failed.get()?.let { throw IllegalStateException("ToTS: $it") }
            if (!process.isAlive) throw IllegalStateException("ToTS: процесс завершился")
            val session = TotsSession(process, server, sessionDir, lastError)
            active = session
            session
        } catch (error: Throwable) {
            runCatching { server.close() }
            runCatching { process.destroy() }
            if (!runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { process.destroyForcibly() }
            }
            handoffThread.interrupt()
            logThread.interrupt()
            sessionDir.deleteRecursively()
            throw error
        }
    }
}
