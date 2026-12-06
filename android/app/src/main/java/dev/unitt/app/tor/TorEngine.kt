package dev.unitt.app.tor

import IPtProxy.Controller
import IPtProxy.IPtProxy
import IPtProxy.OnTransportEvents
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import dev.unitt.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import org.torproject.jni.TorService
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tor + pluggable transports (IPtProxy) как в Orbot: Snowflake по умолчанию,
 * obfs4, meek_lite, пользовательские мосты. Ядро (tun2socks) ходит в Tor SOCKS,
 * DNS — в Tor DNSPort.
 */
object TorEngine {
    /** Порт по умолчанию; реальный берётся из TorService после старта. */
    const val SOCKS_PORT = 9050
    const val DNS_PORT = 5353

    @Volatile var socksPort: Int = SOCKS_PORT
        private set
    @Volatile var dnsPort: Int = DNS_PORT
        private set

    /** Полный адрес слушателя Tor: он может быть и IPv6, не только 127.0.0.1. */
    @Volatile var socksAddr: String = "127.0.0.1:$SOCKS_PORT"
        private set
    @Volatile var dnsAddr: String = "127.0.0.1:$DNS_PORT"
        private set

    @Volatile private var controller: Controller? = null
    @Volatile private var bound = false
    @Volatile private var torService: TorService? = null
    private var conn: ServiceConnection? = null
    private var statusReceiver: android.content.BroadcastReceiver? = null

    fun start(ctx: Context, p: Profile): Result<Unit> = runCatching {
        socksPort = SOCKS_PORT
        dnsPort = DNS_PORT
        socksAddr = "127.0.0.1:$SOCKS_PORT"
        dnsAddr = "127.0.0.1:$DNS_PORT"
        val asset = readBridges(ctx)
        val custom = p.torBridges.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        // Свои мосты — основной способ: если пользователь их задал, берём их.
        val transport = TorBridges.effectiveTransport(p.torTransport, p.torBridges).lowercase()

        var plugin: String? = null
        var pluginKey = ""
        var bridges = emptyList<String>()
        when (transport) {
            "direct" -> Unit
            "obfs4" -> {
                plugin = IPtProxy.Obfs4; pluginKey = "obfs4"
                bridges = custom.ifEmpty { asset.strings("obfs4") }
            }
            "meek" -> {
                plugin = IPtProxy.MeekLite; pluginKey = "meek_lite"
                bridges = custom.ifEmpty { asset.strings("meek") }
            }
            "snowflake-amp" -> {
                plugin = IPtProxy.Snowflake; pluginKey = "snowflake"
                val base = custom.ifEmpty { asset.strings("snowflake") }
                bridges = base.mapIndexed { i, line -> TorBridges.ampBridge(line, i) }
            }
            "webtunnel" -> {
                plugin = IPtProxy.Webtunnel; pluginKey = "webtunnel"
                bridges = custom
                if (bridges.isEmpty()) throw IllegalStateException("нет мостов webtunnel — получите или вставьте их")
            }
            // Авто: свои мосты, если они есть и определяются по типу; иначе Snowflake.
            "auto" -> {
                val use = custom
                if (use.isEmpty()) {
                    plugin = IPtProxy.Snowflake; pluginKey = "snowflake"
                    bridges = asset.strings("snowflake")
                } else {
                    plugin = pluginFor(use); pluginKey = pluginKeyFor(plugin)
                    bridges = use
                }
            }
            "custom" -> {
                if (custom.isEmpty()) throw IllegalStateException("нет мостов — получите или вставьте их")
                plugin = pluginFor(custom)
                pluginKey = pluginKeyFor(plugin)
                bridges = custom
            }
            else -> {
                plugin = IPtProxy.Snowflake; pluginKey = "snowflake"
                bridges = custom.ifEmpty { asset.strings("snowflake") }
            }
        }

        // Controller нужен только с мостами. Direct идёт в Tor напрямую, без IPtProxy.
        var ptPort = 0
        if (plugin != null) {
            val c = controllerOnce(ctx) ?: throw IllegalStateException(
                "IPtProxy не инициализировался (${ptVersions()})${goLogTail()}",
            )
            runCatching { c.stop(plugin) }
            if (plugin == IPtProxy.Snowflake) {
                val amp = transport == "snowflake-amp" || bridges.any { it.contains("192.0.2.") }
                val builtin = bridges.mapNotNull { TorBridges.parse(it) }.firstOrNull()
                if (amp) {
                    c.snowflakeBrokerUrl = TorBridges.AMP_BROKER
                    c.snowflakeFrontDomains = TorBridges.AMP_FRONTS.joinToString(",")
                    c.snowflakeAmpCacheUrl = TorBridges.AMP_CACHE
                } else {
                    c.snowflakeBrokerUrl = builtin?.url?.takeIf { it.isNotBlank() } ?: TorBridges.AMP_BROKER
                    c.snowflakeFrontDomains = builtin?.fronts?.joinToString(",").orEmpty()
                    c.snowflakeAmpCacheUrl = ""
                }
                c.snowflakeIceServers = builtin?.let { bridgeIce(it.raw) }.orEmpty()
                c.snowflakeSqsUrl = ""
                c.snowflakeSqsCreds = ""
                dev.unitt.app.tunnel.CoreController.log(
                    "[tor] Snowflake: broker=${c.snowflakeBrokerUrl} fronts=${c.snowflakeFrontDomains}" +
                        if (amp) " AMP=${c.snowflakeAmpCacheUrl}" else "",
                )
            }
            c.start(plugin, null)
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                val port = c.port(plugin)
                if (port in 1..65535) {
                    ptPort = port.toInt()
                    break
                }
                Thread.sleep(200)
            }
            if (ptPort == 0) throw IllegalStateException("Транспорт $pluginKey не открыл порт${goLogTail()}")
            dev.unitt.app.tunnel.CoreController.log("[tor] транспорт $pluginKey на 127.0.0.1:$ptPort")
        }

        val torrc = buildString {
            // auto: Tor сам выберет свободный порт, реальный спросим у TorService.
            appendLine("AvoidDiskWrites 1")
            appendLine("SocksPort auto")
            appendLine("DNSPort $DNS_PORT")
            // Явно: клиент ходит по адресам из DNS, и любой фильтр SOCKS,
            // отвергающий голые IP, оставит приложения без сети.
            appendLine("SafeSocks 0")
            appendLine("TestSocks 0")
            appendLine("VirtualAddrNetwork 10.192.0.0/10")
            appendLine("AutomapHostsOnResolve 1")
            appendLine("CircuitPadding 1")
            appendLine("DormantClientTimeout 10 minutes")
            appendLine("DormantCanceledByStartup 1")
            appendLine("DisableNetwork 0")
            appendLine("DataDirectory ${File(ctx.filesDir, "tor").absolutePath}")
            if (plugin != null) {
                appendLine("UseBridges 1")
                if (ptPort > 0) appendLine("ClientTransportPlugin $pluginKey socks5 127.0.0.1:$ptPort")
                bridges.forEach { appendLine("Bridge $it") }
            } else {
                appendLine("UseBridges 0")
            }
            val exit = p.torExit.trim().lowercase()
            if (exit.length == 2) {
                appendLine("ExitNodes {$exit}")
                appendLine("StrictNodes 1")
            }
        }
        val defaults = runCatching { TorService.getDefaultsTorrc(ctx).readText() }.getOrDefault("")
        TorService.getTorrc(ctx).writeText(defaults + "\n" + torrc)
        dev.unitt.app.tunnel.CoreController.log("[tor] torrc записан, запускаю TorService")

        bindTor(ctx)
        val svc = torService ?: throw IllegalStateException("TorService недоступен")
        waitTorSocks(svc)
        waitBootstrap(svc)
        waitTorReady()
        refreshDnsPort(svc)
        dev.unitt.app.tunnel.CoreController.log("[tor] SOCKS $socksAddr готов")
    }

    /** Плагин по первой строке моста: webtunnel/obfs4/meek, иначе Snowflake. */
    private fun pluginFor(lines: List<String>): String = when {
        lines.any { it.startsWith("webtunnel ") } -> IPtProxy.Webtunnel
        lines.any { it.startsWith("obfs4 ") } -> IPtProxy.Obfs4
        lines.any { it.startsWith("meek") } -> IPtProxy.MeekLite
        else -> IPtProxy.Snowflake
    }

    private fun pluginKeyFor(plugin: String): String = when (plugin) {
        IPtProxy.Webtunnel -> "webtunnel"
        IPtProxy.Obfs4 -> "obfs4"
        IPtProxy.MeekLite -> "meek_lite"
        else -> "snowflake"
    }

    private fun bridgeIce(line: String): String =
        line.split(Regex("\\s+")).firstOrNull { it.startsWith("ice=") }?.substringAfter('=') ?: ""

    /** Общий IPtProxy.Controller: Moat и Tor обязаны использовать один экземпляр. */
    internal fun sharedController(ctx: Context): Controller? = controllerOnce(ctx)

    /** Реальный SocksPort и статусы Tor приходят из control-соединения TorService. */
    private fun waitTorSocks(svc: TorService) {
        val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) {
            val raw = runCatching { svc.getInfo("net/listeners/socks") }.getOrNull().orEmpty()
            val addr = listenerAddr(raw)
            val port = runCatching { svc.socksPort }.getOrDefault(0)
            if (addr != null) {
                socksAddr = addr
                socksPort = addr.substringAfterLast(':').toIntOrNull() ?: port
                dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает SOCKS на $addr")
                return
            }
            if (port > 0) {
                socksPort = port
                dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает SOCKS на порту $port")
                return
            }
            Thread.sleep(500)
        }
        throw IllegalStateException("Tor не открыл SocksPort${goLogTail()}")
    }

    /** Первый адрес из net/listeners: `"127.0.0.1:9050"` или `"[::1]:9050"`. */
    private fun listenerAddr(raw: String): String? {
        val first = raw.trim().removeSurrounding("\"").split(" ").firstOrNull()?.trim('\"') ?: return null
        if (first.isBlank() || !first.contains(':')) return null
        return first
    }

    /** DNSPort мог не подняться: если слушателя нет, ядро уйдёт в DNS через SOCKS. */
    private fun refreshDnsPort(svc: TorService) {
        val raw = runCatching { svc.getInfo("net/listeners/dns") }.getOrNull().orEmpty()
        val addr = listenerAddr(raw)
        if (addr != null) {
            dnsAddr = addr
            dnsPort = addr.substringAfterLast(':').toIntOrNull() ?: DNS_PORT
            dev.unitt.app.tunnel.CoreController.log("[tor] Tor слушает DNS на $addr")
        } else {
            dev.unitt.app.tunnel.CoreController.log("[tor] DNSPort не поднят, DNS через SOCKS")
        }
    }

    /**
     * Bootstrap 100% ещё не значит, что SOCKS принимает соединения: в первом
     * прогоне запросы к 127.0.0.1:9050 падали по таймауту, Android получал
     * SERVFAIL и браузер потом не мог разрешить имя. Ждём реального CONNECT.
     */
    private fun waitTorReady() {
        val end = System.currentTimeMillis() + 180_000
        var attempt = 0
        while (System.currentTimeMillis() < end) {
            attempt++
            val err = probeTor()
            if (err == null) {
                dev.unitt.app.tunnel.CoreController.log("[tor] SOCKS готов (попытка $attempt)")
                return
            }
            if (attempt <= 5 || attempt % 10 == 0) {
                dev.unitt.app.tunnel.CoreController.log("[tor] SOCKS пока не готов (попытка $attempt): $err")
            }
            Thread.sleep(2000)
        }
        throw IllegalStateException("Tor не принимает SOCKS через 180 с${goLogTail()}")
    }

    /** null = Tor реально проксирует, иначе текст ошибки. */
    private fun probeTor(): String? {
        var s: java.net.Socket? = null
        return try {
            s = java.net.Socket()
            s.connect(java.net.InetSocketAddress("127.0.0.1", socksPort), 5000)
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

    private fun waitBootstrap(svc: TorService) {
        // Orbot не сдаётся по таймауту: мосты могут оживать после серии отказов.
        val end = System.currentTimeMillis() + 15 * 60_000
        var lastPct = -1
        var lastChange = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            val phase = runCatching { svc.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty()
            val pct = Regex("PROGRESS=(\\d+)").find(phase)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            if (pct != lastPct && pct >= 0) {
                lastPct = pct
                lastChange = System.currentTimeMillis()
                dev.unitt.app.tunnel.CoreController.setTorProgress(pct)
                dev.unitt.app.tunnel.CoreController.log("[tor] bootstrap $pct%")
            }
            if (pct >= 100) {
                dev.unitt.app.tunnel.CoreController.setTorProgress(-1)
                return
            }
            val stalled = System.currentTimeMillis() - lastChange
            if (stalled in 45_000..45_400) {
                dev.unitt.app.tunnel.CoreController.log(
                    "[tor] bootstrap стоит на $lastPct% — мост не отвечает, жду другие",
                )
            }
            Thread.sleep(1500)
        }
        throw IllegalStateException("Tor не загрузился (bootstrap $lastPct%)${goLogTail()}")
    }

    /**
     * IPtProxy.newController возвращает null, когда Go-сторона не смогла создать
     * Controller (каталог, лог-файл, инициализация транспортов). Публичный
     * конструктор в этом случае получает NULL_REFNUM и падает в trackGoRef.
     * Перебираем каталоги и режим логов, чтобы найти рабочий вариант.
     */
    /**
     * Один Controller на процесс, как в Orbot. Повторный NewController после
     * stop() возвращает nil: глобальное состояние транспортов уже инициализировано.
     */
    private fun controllerOnce(ctx: Context): Controller? {
        controller?.let { return it }
        synchronized(this) {
            controller?.let { return it }
            val c = newController(ctx) ?: return null
            controller = c
            return c
        }
    }

    private fun newController(ctx: Context): Controller? {
        val events = object : OnTransportEvents {
            override fun connected(name: String?) {}
            override fun error(name: String?, error: Exception?) {}
            override fun stopped(name: String?, error: Exception?) {}
        }
        for (base in listOf(ctx.filesDir, ctx.noBackupFilesDir, ctx.cacheDir)) {
            val dir = File(base, "iptproxy").apply { mkdirs() }
            for (logging in listOf(false, true)) {
                val c = runCatching {
                    IPtProxy.newController(dir.absolutePath, true, logging, "INFO", events)
                }.getOrNull()
                if (c != null) {
                    dev.unitt.app.tunnel.CoreController.log("[tor] PT init: ${dir.absolutePath}, logging=$logging")
                    return c
                }
            }
        }
        return null
    }

    private fun ptVersions(): String = runCatching {
        "lyrebird ${IPtProxy.lyrebirdVersion()}, snowflake ${IPtProxy.snowflakeVersion()}"
    }.getOrElse { "IPtProxy не загрузился: ${it.message}" }

    /** Хвост Go-лога (gomobile пишет в logcat с тегом GoLog/IPtProxy). */
    private fun goLogTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "200", "-s", "GoLog:V", "IPtProxy:V"))
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
        p.inputStream.bufferedReader().readText().trim().takeLast(1200).let { if (it.isEmpty()) "" else "\n$it" }
    }.getOrDefault("")

    private fun bindTor(ctx: Context) {
        if (bound) return
        registerTorStatus(ctx)
        val latch = CountDownLatch(1)
        val sc = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val svc = (binder as? TorService.LocalBinder)?.getService()
                if (svc == null) {
                    dev.unitt.app.tunnel.CoreController.log(
                        "[tor] binder ${binder?.javaClass?.name} не LocalBinder",
                    )
                    latch.countDown()
                    return
                }
                torService = svc
                Thread {
                    runCatching {
                        val end = System.currentTimeMillis() + 60_000
                        while (svc.torControlConnection == null && System.currentTimeMillis() < end) {
                            Thread.sleep(300)
                        }
                    }
                    latch.countDown()
                }.start()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                bound = false
                torService = null
            }
        }
        ctx.bindService(Intent(ctx, TorService::class.java), sc, Context.BIND_AUTO_CREATE)
        conn = sc
        if (!latch.await(60, TimeUnit.SECONDS)) {
            throw IllegalStateException("TorService не подключился за 60 с")
        }
        if (torService == null) throw IllegalStateException("TorService вернул не локальный binder")
        bound = true
        dev.unitt.app.tunnel.CoreController.log("[tor] TorService подключён")
    }

    /** Статусы и ошибки TorService транслируются в лог приложения. */
    private fun registerTorStatus(ctx: Context) {
        if (statusReceiver != null) return
        runCatching { TorService.setBroadcastPackageName(ctx.packageName) }
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == TorService.ACTION_ERROR) {
                    val msg = intent.getStringExtra("android.intent.extra.TEXT") ?: return
                    dev.unitt.app.tunnel.CoreController.log("[ERR] Tor: $msg")
                    return
                }
                val status = intent?.getStringExtra(TorService.EXTRA_STATUS) ?: return
                dev.unitt.app.tunnel.CoreController.log("[tor] статус: $status")
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                ctx,
                r,
                android.content.IntentFilter().apply {
                    addAction(TorService.ACTION_STATUS)
                    addAction(TorService.ACTION_ERROR)
                },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            statusReceiver = r
        }
    }

    private fun waitPort(port: Int, timeoutMs: Long) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            try {
                Socket().use {
                    it.connect(InetSocketAddress("127.0.0.1", port), 500)
                    return
                }
            } catch (_: Exception) {
            }
            Thread.sleep(300)
        }
        throw IllegalStateException("Tor SOCKS не поднялся на $port")
    }

    private fun readBridges(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.assets.open("builtin-bridges.json").bufferedReader().readText())
    }.getOrDefault(JSONObject())

    private fun JSONObject.strings(key: String): List<String> {
        val a: JSONArray = optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull {
            a.optString(it).takeIf { s -> s.isNotBlank() }
        }
    }

    fun stop(ctx: Context) {
        // Controller не обнуляем: IPtProxy не переживает повторный NewController
        // в одном процессе, остановленных транспортов достаточно.
        runCatching { controller?.stop(IPtProxy.Snowflake) }
        runCatching { controller?.stop(IPtProxy.Obfs4) }
        runCatching { controller?.stop(IPtProxy.MeekLite) }
        conn?.let { runCatching { ctx.unbindService(it) } }
        conn = null
        bound = false
        torService = null
        statusReceiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        statusReceiver = null
    }
}
