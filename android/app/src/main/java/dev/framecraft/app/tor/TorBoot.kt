package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.tunnel.CoreController
import org.torproject.jni.TorService
import java.net.Socket
import java.util.concurrent.TimeUnit

object TorBoot {
    fun waitSocks(
        svc: TorService,
        checkCancel: () -> Unit,
        onSocks: (String, Int) -> Unit,
    ) {
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val raw = runCatching { svc.getInfo("net/listeners/socks") }.getOrNull().orEmpty()
            val addr = listenerAddr(raw)
            val port = runCatching { svc.socksPort }.getOrDefault(0)
            if (addr != null) {
                val p = addr.substringAfterLast(':').toIntOrNull() ?: port
                onSocks(addr, p)
                return
            }
            if (port > 0) {
                onSocks("127.0.0.1:$port", port)
                return
            }
            Thread.sleep(100)
        }
        throw IllegalStateException(UiText.get(R.string.ui_tor_ne_otkryl_socksport) + logTail())
    }

    fun listenerAddr(raw: String): String? {
        val first = raw.trim().removeSurrounding("\"").split(" ").firstOrNull()?.trim('"') ?: return null
        if (first.isBlank() || !first.contains(':')) return null
        return first
    }

    fun refreshDns(svc: TorService, onDns: (String, Int) -> Unit) {
        val raw = runCatching { svc.getInfo("net/listeners/dns") }.getOrNull().orEmpty()
        val addr = listenerAddr(raw)
        if (addr != null) {
            val port = addr.substringAfterLast(':').toIntOrNull() ?: TorEngine.DNS_PORT
            onDns(addr, port)
        }
    }

    fun waitReady(port: Int, checkCancel: () -> Unit, svc: TorService? = null) {
        val started = System.currentTimeMillis()
        val end = started + 120_000
        var attempt = 0
        var lastLog = 0L
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val now = System.currentTimeMillis()
            val circuit = svc?.let { runCatching { it.getInfo("status/circuit-established") }.getOrNull() }
                ?.trim()
                ?.trim('"')
            if (circuit != null && circuit != "1") {
                if (now - lastLog >= 20_000) {
                    lastLog = now
                    CoreController.log(UiText.get(R.string.ui_tor_zhdem_vyhodnuyu_tsepochku_tor_s, (now - started) / 1000))
                }
                Thread.sleep(300)
                continue
            }
            attempt++
            val err = probe(port, 5000)
            if (err == null) {
                val suffix = if (attempt > 1) UiText.get(R.string.ui_proverok, attempt) else ""
                CoreController.log(UiText.get(R.string.ui_tor_socks_gotov_127_0_0_1, port, suffix))
                return
            }
            if (attempt == 1 || now - lastLog >= 15_000) {
                lastLog = now
                CoreController.log(UiText.get(R.string.ui_tor_socks_esche_ne_gotov_s, (now - started) / 1000, err))
            }
            Thread.sleep(350)
        }
        throw IllegalStateException(UiText.get(R.string.ui_tor_ne_prinimaet_socks_cherez_120_s) + logTail())
    }

    fun probe(port: Int = TorEngine.socksPort, timeoutMs: Int = 20_000): String? {
        var s: Socket? = null
        return try {
            s = Socket()
            s.connect(java.net.InetSocketAddress("127.0.0.1", port), 5000)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val g = ByteArray(2)
            if (inp.read(g) != 2 || g[0] != 5.toByte() || g[1] != 0.toByte()) return UiText.get(R.string.ui_net_privetstviya)
            out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0, 80))
            out.flush()
            val rep = ByteArray(10)
            var got = 0
            while (got < 10) {
                val n = inp.read(rep, got, 10 - got)
                if (n <= 0) return UiText.get(R.string.ui_net_otveta)
                got += n
            }
            if (rep[1] != 0.toByte()) "CONNECT rep=${rep[1]}" else null
        } catch (e: Exception) {
            e.message ?: UiText.get(R.string.ui_oshibka_de6012)
        } finally {
            runCatching { s?.close() }
        }
    }

    fun waitBootstrap(
        svc: TorService,
        stallTimeoutSec: Int,
        checkCancel: () -> Unit,
        onProgress: (Int) -> Unit,
    ) {
        val end = System.currentTimeMillis() + 15 * 60_000
        var lastPct = -1
        var lastChange = System.currentTimeMillis()
        var lastPhaseKey = ""
        var lastPhase = ""
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val raw = runCatching { svc.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty().trim()
            val parsed = TorBootstrapText.parse(raw)
            val pct = parsed?.progress ?: -1
            val now = System.currentTimeMillis()
            var changed = false
            if (pct != lastPct && pct >= 0) {
                lastPct = pct
                changed = true
                onProgress(pct)
            }
            val key = TorBootstrapText.key(raw)
            if (raw.isNotEmpty() && key != lastPhaseKey) {
                lastPhaseKey = key
                lastPhase = TorBootstrapText.describe(raw, 160)
                changed = true
                CoreController.log("[tor] bootstrap: $lastPhase")
            }
            if (changed) lastChange = now
            if (pct >= 100) return
            val stalledSec = (now - lastChange) / 1000
            if (stallTimeoutSec > 0 && stalledSec >= stallTimeoutSec) {
                val where = if (lastPct >= 0) UiText.get(R.string.ui_na, lastPct) else ""
                throw TorEngine.TorStalled(
                    UiText.get(R.string.ui_zastoy_bootstrap_dolshe_s, where, stallTimeoutSec) +
                        if (lastPhase.isNotBlank()) " · ${lastPhase.take(120)}" else "",
                )
            }
            Thread.sleep(300)
        }
        throw IllegalStateException(UiText.get(R.string.ui_tor_ne_zagruzilsya_bootstrap, lastPct) + logTail())
    }

    fun logTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-s", "GoLog:V", "IPtProxy:V"))
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
        p.inputStream.bufferedReader().readText().trim().takeLast(1200).let { if (it.isEmpty()) "" else "\n$it" }
    }.getOrDefault("")
}
