package dev.unitt.app.tor

import dev.unitt.app.tunnel.CoreController
import org.torproject.jni.TorService
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Ожидания после запуска Tor: SOCKS, bootstrap, готовность и DNS.
 * Вызывается из TorEngine в рамках одной попытки и прерывается отменой.
 */
object TorBoot {
    fun waitSocks(
        svc: TorService,
        isCancelled: () -> Boolean,
        onSocks: (String, Int) -> Unit,
    ) {
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) {
            if (isCancelled()) throw TorEngine.TorCancelled()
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
            Thread.sleep(500)
        }
        throw IllegalStateException("Tor не открыл SocksPort" + logTail())
    }

    /** Первый адрес из net/listeners: `"127.0.0.1:9050"` или `"[::1]:9050"`. */
    fun listenerAddr(raw: String): String? {
        val first = raw.trim().removeSurrounding("\"").split(" ").firstOrNull()?.trim('"') ?: return null
        if (first.isBlank() || !first.contains(':')) return null
        return first
    }

    /** DNSPort мог не подняться: если слушателя нет, ядро уйдёт в DNS через SOCKS. */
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

    /**
     * Bootstrap 100% ещё не значит, что SOCKS принимает соединения: ждём
     * реального CONNECT, иначе Android получит SERVFAIL и браузер не откроется.
     */
    fun waitReady(port: Int, isCancelled: () -> Boolean) {
        val end = System.currentTimeMillis() + 180_000
        var attempt = 0
        while (System.currentTimeMillis() < end) {
            if (isCancelled()) throw TorEngine.TorCancelled()
            attempt++
            val err = probe(port)
            if (err == null) {
                CoreController.log("[tor] SOCKS готов (попытка $attempt)")
                return
            }
            if (attempt <= 3 || attempt % 15 == 0) {
                CoreController.log("[tor] SOCKS пока не готов (попытка $attempt): $err")
            }
            Thread.sleep(2000)
        }
        throw IllegalStateException("Tor не принимает SOCKS через 180 с" + logTail())
    }

    /** null = Tor реально проксирует, иначе текст ошибки. */
    fun probe(port: Int = TorEngine.socksPort): String? {
        var s: Socket? = null
        return try {
            s = Socket()
            s.connect(java.net.InetSocketAddress("127.0.0.1", port), 5000)
            s.soTimeout = 20000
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
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        // Orbot не сдаётся: мосты могут оживать после серии отказов.
        val end = System.currentTimeMillis() + 15 * 60_000
        var lastPct = -1
        var lastChange = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            if (isCancelled()) throw TorEngine.TorCancelled()
            val phase = runCatching { svc.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty()
            val pct = Regex("PROGRESS=(\\d+)").find(phase)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            if (pct != lastPct && pct >= 0) {
                lastPct = pct
                lastChange = System.currentTimeMillis()
                onProgress(pct)
                if (pct == 100 || (pct >= 10 && pct % 10 == 0)) CoreController.log("[tor] bootstrap $pct%")
            }
            if (pct >= 100) return
            val stalledSec = (System.currentTimeMillis() - lastChange) / 1000
            if (stallTimeoutSec > 0 && stalledSec >= stallTimeoutSec) {
                throw TorEngine.TorStalled("застой bootstrap на $lastPct% дольше $stallTimeoutSec с")
            }
            if (stalledSec == 45L) {
                CoreController.log("[tor] bootstrap стоит на $lastPct% — мост не отвечает")
            }
            Thread.sleep(1500)
        }
        throw IllegalStateException("Tor не загрузился (bootstrap $lastPct%)" + logTail())
    }

    /** Хвост Go-лога (gomobile пишет в logcat с тегом GoLog/IPtProxy). */
    fun logTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-s", "GoLog:V", "IPtProxy:V"))
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
        p.inputStream.bufferedReader().readText().trim().takeLast(1200).let { if (it.isEmpty()) "" else "\n$it" }
    }.getOrDefault("")
}
