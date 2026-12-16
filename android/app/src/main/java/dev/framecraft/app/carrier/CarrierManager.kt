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

    fun isRunning(): Boolean = process?.isAlive() == true
    fun currentSocksPort(): Int = socksPort
    fun currentKind(): CarrierKind? = currentKind

    @Synchronized
    fun start(context: Context, profile: Profile, dns: List<String> = listOf("1.1.1.1", "8.8.8.8")): Result<Int> = runCatching {
        stop()
        val kind = NativeCarrierRegistry.kindFor(profile.protocol, profile.method)
            ?: error("Native carrier для протокола «${profile.protocol}» не поддерживается")
        val binary = NativeCarrierRegistry.executable(context, kind)
            ?: error("Библиотека ${kind.executable} не найдена (протокол ${kind.protocol})")
        val tcpPort = ServerSocket(0).use { it.localPort }
        val udpPort = DatagramSocket(0).use { it.localPort }
        val creds = CarrierBridgeCredentials.fresh()
        val dir = File(context.noBackupFilesDir, "carriers/${kind.protocol}-${System.currentTimeMillis()}")
        val config = NativeCarrierRegistry.buildConfig(
            profile = profile,
            socksPort = tcpPort,
            udpPort = udpPort,
            credentials = creds,
            dns = dns,
            deviceId = profile.id,
            systemDns = dns,
        )
        _state.value = CarrierState(protocol = kind.protocol, socksPort = tcpPort, message = "Запуск ${kind.protocol}")
        val logs = ArrayDeque<String>()
        val cp = CarrierProcess.start(binary, kind, config, dir).getOrElse { e ->
            _state.value = _state.value.copy(error = e.message ?: "Ошибка запуска", message = "")
            throw e
        }
        process = cp
        sessionDir = dir
        currentKind = kind
        socksPort = tcpPort
        credentials = creds
        val ready = SocksProbe.waitReady(tcpPort, creds.username, creds.password, 90_000L) { cp.isAlive() }
        if (!ready || !cp.isAlive()) {
            val reason = cp.lastError.ifBlank { "SOCKS5 не поднялся за 90 с" }
            cp.stop()
            process = null
            _state.value = CarrierState(protocol = kind.protocol, error = reason, message = "Ошибка ${kind.protocol}")
            error(reason)
        }
        _state.value = CarrierState(
            running = true,
            protocol = kind.protocol,
            socksPort = tcpPort,
            message = "${kind.protocol} готов",
        )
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
