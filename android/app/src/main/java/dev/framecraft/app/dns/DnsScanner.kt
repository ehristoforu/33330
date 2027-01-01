package dev.framecraft.app.dns
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

object DnsScanner {
    private val _state = MutableStateFlow(DnsScanState())
    val state: StateFlow<DnsScanState> = _state

    private val lock = Any()
    private val cancelled = AtomicBoolean(false)
    private var process: Process? = null
    private var workThread: Thread? = null

    private val ansi = Regex("\\u001B\\[[;?0-9]*[ -/]*[@-~]")

    fun start(context: Context, profile: Profile?, resolvers: List<String>) {
        val cleaned = resolvers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        dev.framecraft.app.tunnel.CoreController.log(
            UiText.get(R.string.ui_scan_start_rezolverov, profile?.protocol ?: "udp", cleaned.size),
        )
        if (cleaned.isEmpty()) {
            _state.value = DnsScanState(phase = "failed", error = UiText.get(R.string.ui_dobavte_hotya_by_odin_rezolver), message = UiText.get(R.string.ui_net_rezolverov))
            return
        }
        stop()
        cancelled.set(false)
        val protocol = profile?.protocol?.lowercase().orEmpty()
        val app = context.applicationContext
        val engineKind = if (profile != null && protocol in setOf("cottendns", "stormdns")) {
            NativeCarrierRegistry.kindFor(protocol)
        } else null
        val binary = engineKind?.let { NativeCarrierRegistry.executable(app, it) }
        if (profile != null && engineKind != null && binary != null) {
            dev.framecraft.app.tunnel.CoreController.log(UiText.get(R.string.ui_scan_dvizhok, profile.protocol))
            startEngineScan(app, profile, binary, engineKind.executable, cleaned)
        } else {
            dev.framecraft.app.tunnel.CoreController.log(UiText.get(R.string.ui_scan_dvizhok_udp))
            startUdpScan(cleaned)
        }
    }

    fun stop() {
        cancelled.set(true)
        val active = synchronized(lock) { process }
        runCatching { active?.destroy() }
        val worker = synchronized(lock) { workThread }
        if (worker != null && worker !== Thread.currentThread()) {
            runCatching { worker.join(800) }
        }
        val current = _state.value
        if (current.running) {
            _state.value = current.copy(running = false, phase = "cancelled", message = UiText.get(R.string.ui_skan_ostanovlen), finishedAtMs = System.currentTimeMillis())
        }
        synchronized(lock) {
            process = null
            workThread = null
        }
    }

    private fun startEngineScan(context: Context, profile: Profile, binary: File, executable: String, resolvers: List<String>) {
        val started = System.currentTimeMillis()
        _state.value = DnsScanState(
            running = true,
            phase = "running",
            engine = profile.protocol,
            total = resolvers.size,
            message = UiText.get(R.string.ui_zapusk_proverki_cherez, profile.protocol),
            startedAtMs = started,
        )
        val thread = thread(name = "framecraft-dns-scan-engine", isDaemon = true, start = false) {
            val dir = File(context.noBackupFilesDir, "dns-scan/${System.currentTimeMillis()}")
            try {
                if (!dir.mkdirs() && !dir.isDirectory) error(UiText.get(R.string.ui_ne_udalos_sozdat_katalog_skanera))
                val config = NativeCarrierRegistry.buildScanConfig(profile, resolvers)
                val configFile = File(dir, "scan.json")
                configFile.writeText(config, Charsets.UTF_8)
                val proc = ProcessBuilder(binary.absolutePath, "--framecraft-config", configFile.absolutePath, "--scan-only")
                    .directory(dir)
                    .redirectErrorStream(true)
                    .start()
                synchronized(lock) { process = proc }
                if (cancelled.get()) {
                    runCatching { proc.destroy() }
                }
                var lastLine = ""
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.replace(ansi, "").trim()
                        if (line.isNotEmpty()) {
                            lastLine = line
                            if (!cancelled.get()) handleEngineLine(line)
                        }
                    }
                }
                val exit = runCatching { proc.waitFor() }.getOrDefault(-1)
                if (cancelled.get()) {
                    finish("cancelled", UiText.get(R.string.ui_skan_ostanovlen))
                    return@thread
                }
                val current = _state.value
                if (current.phase == "completed" || exit == 0) {
                    finish("completed", if (current.valid > 0) UiText.get(R.string.ui_gotovo_rabochih_rezolverov, current.valid) else UiText.get(R.string.ui_gotovo_rabochih_rezolverov_ne_naydeno))
                } else {
                    val reason = lastLine.take(220).ifBlank { UiText.get(R.string.ui_dvizhok_zavershilsya_s_kodom, exit) }
                    finish("failed", UiText.get(R.string.ui_oshibka_skanera, reason), reason)
                }
            } catch (error: Throwable) {
                if (cancelled.get()) {
                    finish("cancelled", UiText.get(R.string.ui_skan_ostanovlen))
                } else {
                    val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    finish("failed", UiText.get(R.string.ui_oshibka_skanera, message), message)
                }
            } finally {
                runCatching { dir.deleteRecursively() }
                synchronized(lock) {
                    if (process != null && !process!!.isAlive) process = null
                }
            }
        }
        synchronized(lock) { workThread = thread }
        thread.start()
    }

    private fun handleEngineLine(line: String) {
        synchronized(lock) { _state.value = DnsScanParser.apply(_state.value, line) }
    }

    private fun startUdpScan(resolvers: List<String>) {
        val started = System.currentTimeMillis()
        _state.value = DnsScanState(
            running = true,
            phase = "running",
            engine = "udp",
            total = resolvers.size,
            message = UiText.get(R.string.ui_dns_proverka_rezolverov),
            startedAtMs = started,
        )
        val endpoints = resolvers.mapNotNull { resolverEndpoint(it) }
        if (endpoints.isEmpty()) {
            _state.value = _state.value.copy(running = false, phase = "failed", error = UiText.get(R.string.ui_nekorrektnye_adresa_rezolverov), message = UiText.get(R.string.ui_net_validnyh_adresov))
            return
        }
        val thread = thread(name = "framecraft-dns-scan-udp", isDaemon = true, start = false) {
            val index = AtomicInteger(0)
            val workers = minOf(16, endpoints.size)
            val threads = (0 until workers).map { worker ->
                thread(name = "framecraft-dns-scan-udp-$worker", isDaemon = true, start = false) {
                    while (!cancelled.get()) {
                        val i = index.getAndIncrement()
                        if (i >= endpoints.size) break
                        val (label, host, port) = endpoints[i]
                        val ok = probeUdp(host, port)
                        synchronized(lock) {
                            val current = _state.value
                            val validList = if (ok) (current.validResolvers + label).distinct() else current.validResolvers
                            val rejectedList = if (!ok) (current.rejectedResolvers + label).distinct() else current.rejectedResolvers
                            val completed = minOf(current.total, maxOf(current.completed + 1, validList.size + rejectedList.size))
                            _state.value = current.copy(
                                completed = completed,
                                validResolvers = validList,
                                rejectedResolvers = rejectedList,
                                valid = validList.size,
                                rejected = rejectedList.size,
                                message = UiText.get(R.string.ui_provereno_iz, completed, current.total),
                            )
                        }
                    }
                }
            }
            threads.forEach { it.start() }
            threads.forEach { runCatching { it.join() } }
            if (cancelled.get()) {
                finish("cancelled", UiText.get(R.string.ui_skan_ostanovlen))
            } else {
                val current = _state.value
                finish("completed", UiText.get(R.string.ui_gotovo_iz, current.validResolvers.size, endpoints.size))
            }
        }
        synchronized(lock) { workThread = thread }
        thread.start()
    }

    private data class Endpoint(val label: String, val host: String, val port: Int)

    private fun resolverEndpoint(raw: String): Endpoint? {
        val normalized = dev.framecraft.app.carrier.DnsResolverPool.normalizeForScan(raw)
            ?: dev.framecraft.app.carrier.SoarConfig.normalizeResolver(raw)
            ?: return null
        if (normalized.contains("://")) return null
        val host: String
        val port: Int
        if (normalized.startsWith("[")) {
            val end = normalized.indexOf(']')
            if (end <= 1) return null
            host = normalized.substring(1, end)
            port = normalized.substring(end + 1).removePrefix(":").toIntOrNull() ?: 53
        } else {
            val colon = normalized.lastIndexOf(':')
            if (colon > 0 && normalized.indexOf(':') == colon) {
                host = normalized.substring(0, colon)
                port = normalized.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                host = normalized
                port = 53
            }
        }
        if (host.isBlank() || port !in 1..65535) return null
        return Endpoint("$host:$port", host, port)
    }

    private fun probeUdp(host: String, port: Int): Boolean {
        val query = buildQuery()
        val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 2500
                socket.connect(address, port)
                socket.send(DatagramPacket(query, query.size))
                val buffer = ByteArray(512)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                response.length >= 12 && response.data[0] == query[0] && response.data[1] == query[1] && (response.data[3].toInt() and 0x0f) in setOf(0, 3)
            }
        }.getOrDefault(false)
    }

    internal fun buildQuery(): ByteArray {
        val name = "example.com"
        val out = ArrayList<Byte>(32)
        repeat(12) { out.add(0) }
        out[0] = 0x12
        out[1] = 0x34
        out[2] = 0x01
        out[5] = 0x01
        for (label in name.split('.')) {
            out.add(label.length.toByte())
            label.forEach { out.add(it.code.toByte()) }
        }
        out.add(0)
        out.add(0)
        out.add(1)
        out.add(0)
        out.add(1)
        return out.toByteArray()
    }

    private fun finish(phase: String, message: String, error: String = "") {
        runCatching {
            val cur = _state.value
            dev.framecraft.app.tunnel.CoreController.log(
                UiText.get(R.string.ui_scan_rabochih_otkloneno, phase, cur.valid, cur.rejected, message.take(80)) +
                    if (error.isNotBlank()) " · ${error.take(80)}" else "",
            )
        }
        synchronized(lock) {
            val current = _state.value
            _state.value = current.copy(
                running = false,
                phase = phase,
                message = message,
                error = error,
                testingPaths = emptyList(),
                completed = if (phase == "completed") maxOf(current.completed, current.total) else current.completed,
                finishedAtMs = System.currentTimeMillis(),
            )
        }
    }
}
