package dev.framecraft.app.carrier

import android.content.Context
import dev.framecraft.app.data.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.DatagramSocket
import java.net.ServerSocket

data class CarrierState(
    val running: Boolean = false,
    val protocol: String = "",
    val socksPort: Int = 0,
    val message: String = "",
    val error: String = "",
    val logs: List<String> = emptyList(),
)

object CarrierManager {
    private val _state = MutableStateFlow(CarrierState())
    val state: StateFlow<CarrierState> = _state

    @Volatile private var process: CarrierProcess? = null
    @Volatile private var sessionDir: File? = null
    @Volatile private var currentKind: CarrierKind? = null
    @Volatile private var socksPort = 0
    @Volatile private var credentials: CarrierBridgeCredentials? = null

    fun isRunning(): Boolean {
        val current = process ?: return false
        if (!current.isAlive()) return false
        val lost = current.turnAccountLostReason()
        if (lost != null) {
            markDead(lost)
            return false
        }
        return true
    }
    fun currentSocksPort(): Int = socksPort
    fun currentKind(): CarrierKind? = currentKind
    fun currentCredentials(): CarrierBridgeCredentials? = credentials

    @Synchronized
    fun start(
        context: Context,
        profile: Profile,
        dns: List<String> = listOf("1.1.1.1", "8.8.8.8"),
        readyTimeoutMs: Long = 90_000L,
    ): Result<Int> = runCatching {
        stop()
        val kind = NativeCarrierRegistry.kindForProfile(profile)
            ?: error("Native carrier для протокола «${profile.protocol}» не поддерживается")
        require(kind != CarrierKind.TOTS) { "ToTS запускается через системный TUN-сервис" }
        val binary = NativeCarrierRegistry.executable(context, kind)
            ?: error("Библиотека ${kind.executable} не найдена (протокол ${kind.protocol})")
        val tcpPort = ServerSocket(0).use { it.localPort }
        val udpPort = DatagramSocket(0).use { it.localPort }
        val creds = if (kind == CarrierKind.JOREY) CarrierBridgeCredentials("", "") else CarrierBridgeCredentials.fresh()
        val dir = File(context.noBackupFilesDir, "carriers/${kind.protocol}-${System.currentTimeMillis()}")
        require(dir.mkdirs() || dir.isDirectory) { "Не удалось создать каталог carrier" }
        val stateDir = File(dir, "state").apply { mkdirs() }
        val freeturnState = if (kind == CarrierKind.FREETURN || kind == CarrierKind.FREETURN_TCP) {
            File(dir, "freeturn").apply { mkdirs() }
        } else {
            stateDir
        }
        val config = NativeCarrierRegistry.buildConfig(
            profile = profile,
            socksPort = tcpPort,
            udpPort = udpPort,
            credentials = creds,
            dns = dns,
            deviceId = profile.id,
            systemDns = dns,
            stateDir = freeturnState.absolutePath,
            privateDir = context.noBackupFilesDir.absolutePath,
        )
        _state.value = CarrierState(protocol = kind.protocol, socksPort = tcpPort, message = "Запуск ${kind.protocol}")
        fun appLog(line: String) {
            runCatching { dev.framecraft.app.tunnel.CoreController.log(line) }
        }
        val isDns = NativeCarrierRegistry.isDnsProtocol(profile.protocol)
        val label = if (isDns) "dns" else "carrier"
        appLog("[$label] ${kind.protocol}: запуск ${kind.executable}")
        dev.framecraft.app.tunnel.CoreController.updatePipeline(provider = dev.framecraft.app.tunnel.PipelineStepState.RUNNING)
        val cp = CarrierProcess.start(binary, kind, config, dir, onLog = { line -> if (line.isNotBlank()) appLog("[${kind.protocol}] $line") }).getOrElse { e ->
            _state.value = _state.value.copy(error = e.message ?: "Ошибка запуска", message = "")
            dev.framecraft.app.tunnel.CoreController.failPipeline()
            throw e
        }
        process = cp
        sessionDir = dir
        currentKind = kind
        socksPort = tcpPort
        credentials = creds
        dev.framecraft.app.tunnel.CoreController.updatePipeline(
            provider = dev.framecraft.app.tunnel.PipelineStepState.OK,
            carrier = dev.framecraft.app.tunnel.PipelineStepState.RUNNING,
            auth = dev.framecraft.app.tunnel.PipelineStepState.RUNNING,
        )
        appLog("[$label] ${kind.protocol}: ожидание SOCKS5")
        val ready = SocksProbe.waitReady(tcpPort, creds.username, creds.password, readyTimeoutMs) { cp.isAlive() }
        if (!ready || !cp.isAlive()) {
            val reason = cp.lastError.ifBlank { "SOCKS5 не поднялся за ${readyTimeoutMs / 1000} с" }
            cp.stop()
            process = null
            _state.value = CarrierState(protocol = kind.protocol, error = reason, message = "Ошибка ${kind.protocol}")
            dev.framecraft.app.tunnel.CoreController.failPipeline()
            appLog("[$label] ${kind.protocol}: ошибка — $reason")
            error(reason)
        }
        _state.value = CarrierState(
            running = true,
            protocol = kind.protocol,
            socksPort = tcpPort,
            message = "${kind.protocol} готов",
        )
        dev.framecraft.app.tunnel.CoreController.updatePipeline(
            carrier = dev.framecraft.app.tunnel.PipelineStepState.OK,
            auth = dev.framecraft.app.tunnel.PipelineStepState.OK,
        )
        appLog("[$label] ${kind.protocol}: SOCKS5 готов на 127.0.0.1:$tcpPort")
        tcpPort
    }.onFailure { e ->
        _state.value = _state.value.copy(running = false, error = e.message ?: "Ошибка", message = "")
    }

    @Synchronized
    fun stop() {
        runCatching { process?.stop() }
        process = null
        sessionDir?.let { runCatching { it.deleteRecursively() } }
        sessionDir = null
        currentKind = null
        socksPort = 0
        credentials = null
        if (_state.value.running || _state.value.socksPort != 0) {
            _state.value = CarrierState()
        }
    }

    fun markDead(reason: String) {
        if (_state.value.running) {
            _state.value = _state.value.copy(running = false, error = reason, message = "")
        }
    }
}
