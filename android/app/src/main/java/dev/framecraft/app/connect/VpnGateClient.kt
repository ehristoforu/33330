package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.data.AppSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64
import java.util.concurrent.TimeUnit

object VpnGateClient {
    const val API_URL = "https://www.vpngate.net/api/iphone/"
    private const val CACHE_TTL_MS = 30L * 60 * 1000
    private const val MAX_PROFILES = 4
    private val lock = Any()

    data class Server(
        val hostName: String,
        val ip: String,
        val score: Long,
        val ping: Int,
        val speed: Long,
        val countryLong: String,
        val countryShort: String,
        val configBase64: String,
    )

    data class ParsedConfig(
        val server: String,
        val port: Int,
        val network: String,
        val cipher: String,
        val dataCiphers: List<String>,
        val auth: String,
        val tlsVersionMin: String,
        val caPem: String,
        val clientCertPem: String,
        val clientKeyPem: String,
    )

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun ensure(context: Context, force: Boolean = false): Result<ModeSecrets.VpnGateCache> = synchronized(lock) {
        val cached = ModeSecrets.loadVpnGateCache(context)
        val fresh = cached != null && !force && System.currentTimeMillis() - cached.fetchedAtMs < CACHE_TTL_MS
        if (fresh) return Result.success(cached!!)
        refresh(context).recoverCatching { error -> cached ?: throw error }
    }

    fun refresh(context: Context): Result<ModeSecrets.VpnGateCache> = runCatching {
        val request = Request.Builder().url(API_URL).header("User-Agent", "FrameCraft").build()
        val csv = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val servers = parseCsv(csv)
        if (servers.isEmpty()) error("VPN Gate: список серверов пуст")
        val cache = ModeSecrets.VpnGateCache(csv = csv, fetchedAtMs = System.currentTimeMillis())
        ModeSecrets.saveVpnGateCache(context, cache)
        cache
    }

    fun profiles(cache: ModeSecrets.VpnGateCache, settings: AppSettings): List<OpenVpnAttempt> =
        buildAttempts(cache.csv, settings.vpngateSort)

    internal fun parseCsv(text: String): List<Server> {
        val rows = parseRows(text)
        var header: List<String>? = null
        val out = ArrayList<Server>()
        for (row in rows) {
            if (row.isEmpty()) continue
            val first = row.first().trim()
            if (first.isEmpty() || first.startsWith("*")) continue
            if (header == null) {
                header = row.map { it.trim() }
                continue
            }
            val h = header ?: continue
            fun col(name: String): String {
                val index = h.indexOf(name)
                return if (index >= 0 && index < row.size) row[index].trim() else ""
            }
            val ip = col("IP")
            val config = col("OpenVPN_ConfigData_Base64")
            if (ip.isBlank() || config.isBlank()) continue
            out += Server(
                hostName = col("HostName"),
                ip = ip,
                score = col("Score").toLongOrNull() ?: 0L,
                ping = col("Ping").toIntOrNull() ?: 0,
                speed = col("Speed").toLongOrNull() ?: 0L,
                countryLong = col("CountryLong"),
                countryShort = col("CountryShort"),
                configBase64 = config,
            )
        }
        return out
    }

    internal fun parseOvpn(text: String): ParsedConfig? {
        val ca = regexBlock(text, "ca") ?: return null
        val cert = regexBlock(text, "cert").orEmpty()
        val key = regexBlock(text, "key").orEmpty()
        val body = text
            .replace(Regex("<ca>[\\s\\S]*?</ca>"), "")
            .replace(Regex("<cert>[\\s\\S]*?</cert>"), "")
            .replace(Regex("<key>[\\s\\S]*?</key>"), "")
        var server = ""
        var port = 1194
        var network = "tcp"
        var cipher = ""
        var dataCiphers: List<String> = emptyList()
        var auth = ""
        var tlsVersionMin = ""
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val parts = line.split(Regex("\\s+"))
            val keyName = parts[0].lowercase()
            when (keyName) {
                "remote" -> {
                    if (parts.size >= 2) server = parts[1]
                    if (parts.size >= 3) parts[2].toIntOrNull()?.let { port = it }
                    if (parts.size >= 4) network = OpenVpnConfigBuilder.normalizeNetwork(parts[3])
                }
                "proto" -> if (parts.size >= 2) network = OpenVpnConfigBuilder.normalizeNetwork(parts[1])
                "cipher" -> if (parts.size >= 2) cipher = parts[1].uppercase()
                "data-ciphers" -> if (parts.size >= 2) {
                    dataCiphers = parts[1].split(':').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
                }
                "auth" -> if (parts.size >= 2) auth = parts[1].uppercase()
                "tls-version-min" -> if (parts.size >= 2) tlsVersionMin = parts[1]
            }
        }
        if (server.isBlank() || port !in 1..65535) return null
        if (cipher.isBlank() && dataCiphers.isEmpty()) return null
        if (auth.isBlank()) auth = "SHA1"
        return ParsedConfig(
            server = server,
            port = port,
            network = network,
            cipher = cipher.ifBlank { dataCiphers.first() },
            dataCiphers = dataCiphers.ifEmpty { listOf(cipher) },
            auth = auth,
            tlsVersionMin = tlsVersionMin,
            caPem = ca.trim(),
            clientCertPem = cert.trim(),
            clientKeyPem = key.trim(),
        )
    }

    internal fun buildAttempts(csv: String, sort: String): List<OpenVpnAttempt> {
        val servers = sortServers(parseCsv(csv), sort)
        val out = ArrayList<OpenVpnAttempt>()
        for (server in servers) {
            val raw = runCatching {
                String(Base64.getMimeDecoder().decode(server.configBase64), Charsets.UTF_8)
            }.getOrNull() ?: continue
            val cfg = parseOvpn(raw) ?: continue
            val label = listOf(server.countryLong, server.hostName).filter { it.isNotBlank() }.joinToString(" · ")
            out += OpenVpnAttempt(
                OpenVpnProfile(
                    server = cfg.server.ifBlank { server.ip },
                    port = cfg.port,
                    network = cfg.network,
                    cipher = cfg.cipher,
                    dataCiphers = cfg.dataCiphers,
                    auth = cfg.auth,
                    tlsVersionMin = cfg.tlsVersionMin,
                    caPem = cfg.caPem,
                    clientCertPem = cfg.clientCertPem,
                    clientKeyPem = cfg.clientKeyPem,
                    label = label,
                ),
            )
            if (out.size >= MAX_PROFILES) break
        }
        return out
    }

    private fun sortServers(servers: List<Server>, sort: String): List<Server> = when (BaseModeCatalog.normalizeVpngateSort(sort)) {
        "ping" -> servers.sortedWith(
            compareBy<Server> { if (it.ping > 0) it.ping else Int.MAX_VALUE }.thenByDescending { it.score },
        )
        "speed" -> servers.sortedWith(compareByDescending<Server> { it.speed }.thenBy { it.ping.takeIf { p -> p > 0 } ?: Int.MAX_VALUE })
        else -> servers.sortedWith(compareByDescending<Server> { it.score }.thenBy { it.ping.takeIf { p -> p > 0 } ?: Int.MAX_VALUE })
    }

    private fun regexBlock(text: String, tag: String): String? {
        val match = Regex("<$tag>([\\s\\S]*?)</$tag>").find(text) ?: return null
        val value = match.groupValues[1].trim()
        return value.takeIf { it.isNotEmpty() }
    }

    private fun parseRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> Unit
                    '\n' -> {
                        row.add(field.toString())
                        field.setLength(0)
                        if (row.any { it.isNotBlank() }) rows.add(row)
                        row = ArrayList()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            if (row.any { it.isNotBlank() }) rows.add(row)
        }
        return rows
    }
}
