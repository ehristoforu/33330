package dev.framecraft.app.tor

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
                CoreController.log("[tor] Tor слушает SOCKS на $addr")
                return
            }
            if (port > 0) {
                onSocks("127.0.0.1:$port", port)
                CoreController.log("[tor] Tor слушает SOCKS на порту $port")
                return
            }
            Thread.sleep(100)
        }
        throw IllegalStateException("Tor не открыл SocksPort" + logTail())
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
            CoreController.log("[tor] Tor слушает DNS на $addr")
        } else {
            CoreController.log("[tor] DNSPort не поднят, DNS через SOCKS")
        }
    }

    fun waitReady(port: Int, checkCancel: () -> Unit) {
        val end = System.currentTimeMillis() + 180_000
        var attempt = 0
        while (System.currentTimeMillis() < end) {
            checkCancel()
            attempt++
            val err = probe(port, 6000)
            if (err == null) {
                CoreController.log("[tor] SOCKS готов (попытка $attempt)")
                return
            }
            if (attempt <= 3 || attempt % 30 == 0) {
                CoreController.log("[tor] SOCKS пока не готов (попытка $attempt): $err")
            }
            Thread.sleep(400)
        }
        throw IllegalStateException("Tor не принимает SOCKS через 180 с" + logTail())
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
            if (inp.read(g) != 2 || g[0] != 5.toByte() || g[1] != 0.toByte()) return "нет приветствия"
            out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0, 80))
            out.flush()
            val rep = ByteArray(10)
            var got = 0
            while (got < 10) {
                val n = inp.read(rep, got, 10 - got)
                if (n <= 0) return "нет ответа"
                got += n
            }
            if (rep[1] != 0.toByte()) "CONNECT rep=${rep[1]}" else null
        } catch (e: Exception) {
            e.message ?: "ошибка"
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
        var lastHeartbeat = 0L
        var lastPhase = ""
        while (System.currentTimeMillis() < end) {
            checkCancel()
            val phase = runCatching { svc.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty().trim()
            val pct = Regex("PROGRESS=(\\d+)").find(phase)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            if (pct != lastPct && pct >= 0) {
                lastPct = pct
                lastChange = System.currentTimeMillis()
                onProgress(pct)
                if (pct == 100 || (pct >= 10 && pct % 10 == 0)) CoreController.log("[tor] bootstrap $pct%")
            }
            if (pct >= 100) return
            val stalledSec = (System.currentTimeMillis() - lastChange) / 1000
            val now = System.currentTimeMillis()
            if (phase != lastPhase && phase.isNotEmpty()) {
                lastPhase = phase
                CoreController.log("[tor] bootstrap: ${phase.take(180)}")
                lastHeartbeat = now
            } else if (phase.isNotEmpty() && now - lastHeartbeat >= 15_000) {
                lastHeartbeat = now
                CoreController.log("[tor] bootstrap без прогресса ${stalledSec}с: ${phase.take(180)}")
            }
            if (stallTimeoutSec > 0 && stalledSec >= stallTimeoutSec) {
                throw TorEngine.TorStalled(
                    "застой bootstrap на $lastPct% дольше $stallTimeoutSec с" +
                        if (lastPhase.isNotBlank()) " · ${lastPhase.take(160)}" else "",
                )
            }
            Thread.sleep(300)
        }
        throw IllegalStateException("Tor не загрузился (bootstrap $lastPct%)" + logTail())
    }

    fun logTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-s", "GoLog:V", "IPtProxy:V"))
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
        p.inputStream.bufferedReader().readText().trim().takeLast(1200).let { if (it.isEmpty()) "" else "\n$it" }
    }.getOrDefault("")
}
