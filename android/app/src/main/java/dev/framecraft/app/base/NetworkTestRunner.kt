package dev.framecraft.app.base

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

data class NetworkChannelResult(
    val id: String,
    val title: String,
    val ok: Boolean,
    val rttMs: Long,
    val detail: String,
)

data class NetworkTestReport(
    val channels: List<NetworkChannelResult>,
    val recommendation: String,
    val whitelistSuspected: Boolean,
)

object NetworkTestRunner {
    private val dnsQuery = byteArrayOf(
        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x02, 'y'.code.toByte(), 'a'.code.toByte(), 0x02, 'r'.code.toByte(), 'u'.code.toByte(), 0x00,
        0x00, 0x01, 0x00, 0x01,
    )

    fun recommend(baseOk: Boolean, controlOk: Boolean): String = when {
        baseOk -> "base"
        controlOk -> "whitelist"
        else -> "network"
    }

    fun isValidDnsReply(reply: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        if (reply[0] != 0x12.toByte() || reply[1] != 0x34.toByte()) return false
        val rcode = reply[3].toInt() and 0x0f
        val qr = reply[2].toInt() and 0x80
        return qr != 0 && rcode == 0
    }

    suspend fun run(context: Context, strategy: BaseStrategy?, host: String = "www.youtube.com"): NetworkTestReport =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val baseJob = async { probeBase(context, strategy, host) }
                val controlJob = async { probeControl() }
                val dnsJob = async { probeDns() }
                val base = baseJob.await()
                val control = controlJob.await()
                val dns = dnsJob.await()
                NetworkTestReport(
                    channels = listOf(base, control, dns),
                    recommendation = recommend(base.ok, control.ok),
                    whitelistSuspected = !base.ok && control.ok,
                )
            }
        }

    private fun probeBase(context: Context, strategy: BaseStrategy?, host: String): NetworkChannelResult {
        val running = BaseEngine.isRunning()
        var startedHere = false
        val started = when {
            running -> true
            strategy != null -> {
                val code = BaseEngine.start(context, strategy, strategy.sni.ifBlank { host })
                startedHere = code == 0
                code == 0 && BaseEngine.waitSocks(2200)
            }
            else -> false
        }
        val t0 = System.currentTimeMillis()
        val result = if (started) BaseProbe.download(host = host, timeoutMs = 4500) else null
        val ms = System.currentTimeMillis() - t0
        if (startedHere) BaseEngine.stop()
        return when {
            !started -> NetworkChannelResult("base", "Base · YouTube", false, 0L, "не запустился")
            result == null -> NetworkChannelResult("base", "Base · YouTube", false, ms, "нет ответа")
            result.ok -> NetworkChannelResult("base", "Base · YouTube", true, ms, "${result.bytes} Б")
            else -> NetworkChannelResult("base", "Base · YouTube", false, ms, BaseDiagnostics.errorLabel(result.errorKind))
        }
    }

    private fun probeControl(): NetworkChannelResult {
        val hosts = listOf("ya.ru", "vk.com")
        for (host in hosts) {
            val t0 = System.currentTimeMillis()
            val addresses = runCatching { BaseDnsCache.resolve(host) }.getOrDefault(emptyList())
            for (address in addresses.take(2)) {
                val ok = runCatching {
                    Socket().use { socket ->
                        socket.tcpNoDelay = true
                        socket.connect(InetSocketAddress(address, 443), 1800)
                    }
                    true
                }.getOrDefault(false)
                if (ok) {
                    return NetworkChannelResult("control", "Прямой канал · $host", true, System.currentTimeMillis() - t0, "TCP 443")
                }
            }
        }
        return NetworkChannelResult("control", "Прямой канал", false, 0L, "недоступен")
    }

    private fun probeDns(): NetworkChannelResult {
        val servers = listOf("1.1.1.1", "8.8.8.8")
        for (server in servers) {
            val t0 = System.currentTimeMillis()
            val ok = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 1500
                    val address = InetAddress.getByName(server)
                    socket.send(DatagramPacket(dnsQuery, dnsQuery.size, address, 53))
                    val buffer = ByteArray(512)
                    val reply = DatagramPacket(buffer, buffer.size)
                    socket.receive(reply)
                    isValidDnsReply(buffer, reply.length)
                }
            }.getOrDefault(false)
            if (ok) {
                return NetworkChannelResult("dns", "DNS · $server", true, System.currentTimeMillis() - t0, "ответ получен")
            }
        }
        return NetworkChannelResult("dns", "DNS", false, 0L, "нет ответа")
    }
}
