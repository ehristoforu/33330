package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.Profile
import dev.framecraft.app.network.FrameCraftNetworkHelper
import org.json.JSONObject
import java.io.File
import java.net.DatagramSocket
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object QwdttPing {
    private val RESULT = Regex("^PING_RESULT\\|([0-9]{1,9})$")
    private const val AUTH_BUDGET_MS = 20_000L
    private const val HANDSHAKE_MS = 5_000L

    fun parseResult(line: String): Long? =
        RESULT.find(line.trim())?.groupValues?.get(1)?.toLongOrNull()

    fun authorized(line: String): Boolean =
        line.contains("[VK Auth] Success") || line.contains("[VK Auth] Using cached credentials")

    fun prepareProbeConfig(config: JSONObject, host: String, dtlsPort: Int): JSONObject {
        config.put("probe_only", true)
        config.put("interactive_captcha", true)
        config.put("workers", 9)
        config.put("peer", address(host, dtlsPort))
        return config
    }

    private fun address(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith('[')) "[$host]:$port" else "$host:$port"

    fun measure(
        context: Context,
        profile: Profile,
        authBudgetMs: Long = AUTH_BUDGET_MS,
        handshakeMs: Long = HANDSHAKE_MS,
    ): Result<Long> = runCatching {
        val binary = NativeCarrierRegistry.executable(context, CarrierKind.QWDTT)
            ?: error(UiText.get(R.string.ui_biblioteka_libqwdtt_so_ne_naydena))
        val tcpPort = ServerSocket(0).use { it.localPort }
        val udpPort = DatagramSocket(0).use { it.localPort }
        val dns = FrameCraftNetworkHelper.dnsServers(context).ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val root = File(context.cacheDir, "carriers")
        require(root.isDirectory || root.mkdirs()) { UiText.get(R.string.ui_ne_udalos_sozdat_katalog_ping) }
        val prepared = VkTokenRefresh.prepare(context, profile)
        val base = JSONObject(
            NativeCarrierRegistry.buildConfig(
                profile = prepared,
                socksPort = tcpPort,
                udpPort = udpPort,
                credentials = CarrierBridgeCredentials.fresh(),
                dns = dns,
                deviceId = profile.id,
                systemDns = dns,
                stateDir = root.absolutePath,
                privateDir = context.noBackupFilesDir.absolutePath,
            ),
        )
        val host = base.optString("server").trim().ifBlank { prepared.server.host.trim() }
        val port = base.optInt("server_port", prepared.server.port).takeIf { it in 1..65535 } ?: prepared.server.port
        val configJson = prepareProbeConfig(base, host, port).toString()
        val folder = File(root, "ping-" + UUID.randomUUID())
        require(folder.mkdir()) { UiText.get(R.string.ui_ne_udalos_sozdat_katalog_ping) }
        var process: Process? = null
        try {
            val config = File(folder, "config.json")
            config.writeText(configJson, Charsets.UTF_8)
            runCatching {
                config.setReadable(false, false)
                config.setWritable(false, false)
                config.setReadable(true, true)
                config.setWritable(true, true)
            }
            val started = ProcessBuilder(binary.absolutePath, "-config", config.absolutePath, "-ping-only")
                .directory(binary.parentFile)
                .redirectErrorStream(true)
                .apply {
                    environment()["XDG_CACHE_HOME"] = root.absolutePath
                    environment()["HOME"] = folder.absolutePath
                }
                .start()
            process = started
            val latency = AtomicLong(-1L)
            val handshakeDeadline = AtomicLong(0L)
            val interactionRequired = AtomicBoolean(false)
            val reader = Thread({
                runCatching {
                    started.inputStream.bufferedReader().forEachLine { raw ->
                        val line = raw.trim()
                        if (line.startsWith("VK_AUTH_REQUIRED|")) {
                            interactionRequired.set(true)
                            respond(started, "TURN_CREDS|error:cancelled")
                        } else if (line.startsWith("CAPTCHA_SOLVE|")) {
                            interactionRequired.set(true)
                            respond(started, "CAPTCHA_RESULT|error:cancelled")
                        }
                        if (authorized(line)) {
                            handshakeDeadline.compareAndSet(0L, System.nanoTime() + handshakeMs * 1_000_000)
                        }
                        parseResult(line)?.let(latency::set)
                    }
                }
            }, "framecraft-qwdtt-ping").apply {
                isDaemon = true
                start()
            }
            val authDeadline = System.nanoTime() + authBudgetMs * 1_000_000
            while (started.isAlive) {
                val now = System.nanoTime()
                val handshake = handshakeDeadline.get()
                if (handshake == 0L && now > authDeadline) error(UiText.get(R.string.ui_vk_ne_podtverdil_zvonok_vovremya))
                if (handshake != 0L && now > handshake) error("TURN/DTLS handshake timed out")
                Thread.sleep(100)
            }
            reader.join(500)
            val ms = latency.get()
            when {
                ms >= 0 -> ms
                interactionRequired.get() -> error(UiText.get(R.string.ui_trebuetsya_podtverzhdenie_vk_podklyuchite_profil))
                else -> error("TURN/DTLS handshake failed")
            }
        } finally {
            process?.let(::finish)
            runCatching { folder.deleteRecursively() }
        }
    }

    private fun respond(process: Process, line: String) {
        synchronized(process) {
            runCatching {
                process.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
                process.outputStream.flush()
            }
        }
    }

    private fun finish(process: Process) {
        if (process.isAlive) {
            runCatching { process.outputStream.write("STOP\n".toByteArray(Charsets.UTF_8)) }
            runCatching { process.outputStream.flush() }
            runCatching { process.destroy() }
            if (!runCatching { process.waitFor(1, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { process.destroyForcibly() }
            }
        }
        runCatching { process.inputStream.close() }
    }
}
