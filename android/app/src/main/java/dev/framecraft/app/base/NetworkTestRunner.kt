package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.FrameCraftStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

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
    val modeRecommendation: String = "",
    val modeReason: String = "",
)

object NetworkTestRunner {
    private val dnsQuery = byteArrayOf(
        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x02, 'y'.code.toByte(), 'a'.code.toByte(), 0x02, 'r'.code.toByte(), 'u'.code.toByte(), 0x00,
        0x00, 0x01, 0x00, 0x01,
    )
    private val masqueProbeEndpoints = listOf("162.159.198.1" to 443, "162.159.198.2" to 443, "162.159.198.1" to 8443)
    private val masqueQuicHosts = listOf("162.159.198.1", "162.159.198.2")

    fun recommend(baseOk: Boolean, controlOk: Boolean): String = when {
        baseOk -> "base"
        controlOk -> "whitelist"
        else -> "network"
    }

    fun recommendMode(baseOk: Boolean, awgOk: Boolean, masqueOk: Boolean, controlOk: Boolean): Pair<String, String> = when {
        baseOk && awgOk -> BaseModeCatalog.HYBRID to UiText.get(R.string.ui_bazovyy_kanal_i_warp_rabotayut_odnovremenno)
        baseOk -> BaseModeCatalog.BASE to UiText.get(R.string.ui_bazovyy_kanal_rabotaet)
        awgOk -> BaseModeCatalog.AUTOWARP to UiText.get(R.string.ui_warp_rabotaet_bazovyy_rezhim_ne_srabotal)
        masqueOk -> BaseModeCatalog.MASQUE to UiText.get(R.string.ui_masque_rabotaet_ostalnye_kanaly_ne_otvechayut)
        controlOk -> BaseModeCatalog.PSIPHON to UiText.get(R.string.ui_pryamye_resursy_dostupny_nuzhen_kanal)
        else -> BaseModeCatalog.PSIPHON to UiText.get(R.string.ui_pryamye_kanaly_nedostupny_vybran_psiphon)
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
                val awgJob = async { probeAwg(context) }
                val masqueJob = async { probeMasque() }
                val base = baseJob.await()
                val control = controlJob.await()
                val dns = dnsJob.await()
                val awg = awgJob.await()
                val masque = masqueJob.await()
                val (mode, reason) = recommendMode(base.ok, awg.ok, masque.ok, control.ok)
                NetworkTestReport(
                    channels = listOf(base, control, dns, awg, masque),
                    recommendation = recommend(base.ok, control.ok),
                    whitelistSuspected = !base.ok && control.ok,
                    modeRecommendation = mode,
                    modeReason = reason,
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
                code == 0 && BaseEngine.waitSocks(1200)
            }
            else -> false
        }
        val t0 = System.currentTimeMillis()
        val result = if (started) BaseProbe.download(host = host, timeoutMs = 2500) else null
        val ms = System.currentTimeMillis() - t0
        if (startedHere) BaseEngine.stop()
        return when {
            !started -> NetworkChannelResult("base", "Base · YouTube", false, 0L, UiText.get(R.string.ui_ne_zapustilsya))
            result == null -> NetworkChannelResult("base", "Base · YouTube", false, ms, UiText.get(R.string.ui_net_otveta))
            result.ok -> NetworkChannelResult("base", "Base · YouTube", true, ms, UiText.get(R.string.ui_b, result.bytes))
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
                        socket.connect(InetSocketAddress(address, 443), 1200)
                    }
                    true
                }.getOrDefault(false)
                if (ok) {
                    return NetworkChannelResult("control", UiText.get(R.string.ui_pryamoy_kanal, host), true, System.currentTimeMillis() - t0, "TCP 443")
                }
            }
        }
        return NetworkChannelResult("control", UiText.get(R.string.ui_pryamoy_kanal_787dd5), false, 0L, UiText.get(R.string.ui_ne_rabotaet))
    }

    private fun probeDns(): NetworkChannelResult {
        val servers = listOf("1.1.1.1", "8.8.8.8")
        for (server in servers) {
            val t0 = System.currentTimeMillis()
            val ok = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 900
                    val address = InetAddress.getByName(server)
                    socket.send(DatagramPacket(dnsQuery, dnsQuery.size, address, 53))
                    val buffer = ByteArray(512)
                    val reply = DatagramPacket(buffer, buffer.size)
                    socket.receive(reply)
                    isValidDnsReply(buffer, reply.length)
                }
            }.getOrDefault(false)
            if (ok) {
                return NetworkChannelResult("dns", "DNS · $server", true, System.currentTimeMillis() - t0, UiText.get(R.string.ui_otvet_poluchen))
            }
        }
        return NetworkChannelResult("dns", "DNS", false, 0L, UiText.get(R.string.ui_net_otveta))
    }

    private suspend fun probeAwg(context: Context): NetworkChannelResult {
        val t0 = System.currentTimeMillis()
        val result = runCatching {
            val settings = FrameCraftStore(context).load().settings
            val custom = ModeSecrets.loadAwgConfig(context)
            val identity = ModeSecrets.loadWarpIdentity(context)?.takeIf { it.isValid() }
                ?: if (custom != null) {
                    WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
                } else {
                    val enrolled = WarpEngine.enroll(context, android.os.Build.MODEL ?: "Android", 6000L).getOrThrow()
                    ModeSecrets.saveWarpIdentity(context, enrolled)
                    enrolled
                }
            val scanned = WarpEndpoints.load(context)
            val baseCfg = DirectModeConfigBuilder.build(
                identity,
                custom,
                settings,
                BaseModeCatalog.AUTOWARP,
                scanned,
                ModeSecrets.loadWarpScanProfile(context),
            )
            val endpoints = if (custom != null) {
                if (custom.isWarp) {
                    (listOf(custom.endpoint) + scanned + BaseModeCatalog.verifiedEndpoints).distinct().take(4)
                } else {
                    listOf(custom.endpoint)
                }
            } else {
                (scanned + BaseModeCatalog.verifiedEndpoints).distinct().take(4)
            }
            coroutineScope {
                val results = Channel<Result<Pair<Long, String>>>(capacity = endpoints.size)
                val jobs = endpoints.map { endpoint ->
                    launch {
                        val cfg = JSONObject(baseCfg.toString()).put("endpoint", endpoint).toString()
                        val probe = WarpEngine.probeAwg(context, cfg, 1800L)
                        results.trySend(probe.map { it to endpoint })
                    }
                }
                var lastErr: Throwable? = null
                var winner: Pair<Long, String>? = null
                for (i in endpoints.indices) {
                    val res = results.receive()
                    if (res.isSuccess) {
                        winner = res.getOrNull()
                        break
                    }
                    lastErr = res.exceptionOrNull()
                }
                jobs.forEach { it.cancel() }
                winner ?: throw (lastErr ?: IllegalStateException(UiText.get(R.string.ui_awg_ne_otvetil)))
            }
        }
        val elapsed = System.currentTimeMillis() - t0
        return result.fold(
            onSuccess = { (rtt, ep) -> NetworkChannelResult("awg", UiText.get(R.string.ui_avto_warp_handshake), true, rtt, ep) },
            onFailure = { err -> NetworkChannelResult("awg", UiText.get(R.string.ui_avto_warp_handshake), false, elapsed, err.message ?: UiText.get(R.string.ui_net_otveta)) },
        )
    }

    fun isValidQuicNegotiation(reply: ByteArray, length: Int): Boolean {
        if (length < 7) return false
        if ((reply[0].toInt() and 0x80) == 0) return false
        return reply[1] == 0.toByte() && reply[2] == 0.toByte() && reply[3] == 0.toByte() && reply[4] == 0.toByte()
    }

    private fun probeMasqueQuic(host: String): NetworkChannelResult {
        val t0 = System.currentTimeMillis()
        val ok = runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 1200
                val address = InetAddress.getByName(host)
                val pkt = ByteArray(1200)
                pkt[0] = 0xC0.toByte()
                pkt[1] = 0x0A
                pkt[2] = 0x0A
                pkt[3] = 0x0A
                pkt[4] = 0x0A
                pkt[5] = 8
                pkt[14] = 8
                socket.send(DatagramPacket(pkt, pkt.size, address, 443))
                val rxBuf = ByteArray(2048)
                val rx = DatagramPacket(rxBuf, rxBuf.size)
                socket.receive(rx)
                isValidQuicNegotiation(rxBuf, rx.length)
            }
        }.getOrDefault(false)
        return if (ok) NetworkChannelResult("masque", "MASQUE · QUIC", true, System.currentTimeMillis() - t0, host)
        else NetworkChannelResult("masque", "MASQUE · QUIC", false, System.currentTimeMillis() - t0, host)
    }

    private fun probeMasque(): NetworkChannelResult {
        for (host in masqueQuicHosts) {
            val res = probeMasqueQuic(host)
            if (res.ok) return res
        }
        for ((host, port) in masqueProbeEndpoints) {
            val t0 = System.currentTimeMillis()
            val ok = runCatching {
                val address = InetAddress.getByName(host)
                val raw = Socket()
                raw.tcpNoDelay = true
                raw.soTimeout = 1200
                raw.connect(InetSocketAddress(address, port), 1200)
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
                ssl.sslParameters = ssl.sslParameters.apply {
                    serverNames = listOf(SNIHostName("consumer-masque.cloudflareclient.com"))
                }
                ssl.soTimeout = 1200
                ssl.use { it.startHandshake() }
                true
            }.getOrDefault(false)
            if (ok) {
                return NetworkChannelResult("masque", "MASQUE · TLS $port", true, System.currentTimeMillis() - t0, host)
            }
        }
        return NetworkChannelResult("masque", "MASQUE · TLS", false, 0L, UiText.get(R.string.ui_net_otveta))
    }
}
