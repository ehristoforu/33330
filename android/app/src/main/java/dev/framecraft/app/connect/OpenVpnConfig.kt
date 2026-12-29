package dev.framecraft.app.connect

import dev.framecraft.app.xray.XrayGeneratedConfig
import org.json.JSONArray
import org.json.JSONObject

data class Obfs4Remote(
    val remoteIp: String,
    val remotePort: Int,
    val cert: String,
)

data class OpenVpnProfile(
    val server: String,
    val port: Int,
    val network: String,
    val cipher: String = "",
    val dataCiphers: List<String> = emptyList(),
    val auth: String = "",
    val tlsVersionMin: String = "",
    val caPem: String,
    val clientCertPem: String = "",
    val clientKeyPem: String = "",
    val label: String = "",
)

data class OpenVpnAttempt(
    val profile: OpenVpnProfile,
    val obfs: Obfs4Remote? = null,
) {
    val label: String
        get() = buildString {
            append(profile.label.ifBlank { profile.server })
            append(" · ")
            append(profile.network)
            if (obfs != null) append(" · obfs4")
        }
}

internal object PemBlocks {
    private val regex = Regex("-----BEGIN ([A-Z0-9 ]+)-----[\\s\\S]*?-----END \\1-----")

    fun certs(text: String): List<String> =
        regex.findAll(text).filter { it.groupValues[1].contains("CERTIFICATE") }.map { it.value.trim() }.toList()

    fun keys(text: String): List<String> =
        regex.findAll(text).filter { it.groupValues[1].contains("PRIVATE KEY") }.map { it.value.trim() }.toList()

    fun joinCerts(text: String): String = certs(text).joinToString("\n")
    fun joinKeys(text: String): String = keys(text).joinToString("\n")
}

object OpenVpnConfigBuilder {
    private const val VPN_TAG = "vpn"

    fun build(
        profile: OpenVpnProfile,
        socksPort: Int,
        username: String,
        password: String,
    ): Result<XrayGeneratedConfig> = runCatching {
        val server = profile.server.trim()
        require(server.isNotEmpty()) { "не указан сервер" }
        require(profile.port in 1..65535) { "некорректный порт" }
        require(socksPort in 1..65535) { "некорректный порт SOCKS" }
        val network = normalizeNetwork(profile.network)
        val caCerts = PemBlocks.certs(profile.caPem)
        require(caCerts.isNotEmpty()) { "нет CA-сертификата" }
        val clientCerts = PemBlocks.certs(profile.clientCertPem)
        val clientKeys = PemBlocks.keys(profile.clientKeyPem)
        val tls = JSONObject().put("certificate", JSONArray(caCerts))
        if (clientCerts.isNotEmpty()) tls.put("client_certificate", JSONArray(clientCerts))
        if (clientKeys.isNotEmpty()) tls.put("client_key", JSONArray(clientKeys))
        normalizeTlsVersion(profile.tlsVersionMin)?.let { tls.put("version_min", it) }
        val endpoint = JSONObject()
            .put("type", "openvpn-client")
            .put("tag", VPN_TAG)
            .put("server", server)
            .put("server_port", profile.port)
            .put("network", network)
            .put("tls", tls)
        if (profile.cipher.isNotBlank()) endpoint.put("cipher", profile.cipher.trim().uppercase())
        val dataCiphers = profile.dataCiphers.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        if (dataCiphers.isNotEmpty()) endpoint.put("data_ciphers", JSONArray(dataCiphers))
        if (profile.auth.isNotBlank()) endpoint.put("auth", profile.auth.trim().uppercase())
        val inbound = JSONObject()
            .put("type", "socks")
            .put("tag", "proxy-in")
            .put("listen", "127.0.0.1")
            .put("listen_port", socksPort)
            .put("users", JSONArray().put(JSONObject().put("username", username).put("password", password)))
        val dns = JSONObject()
            .put(
                "servers",
                JSONArray()
                    .put(JSONObject().put("type", "local").put("tag", "dns-direct"))
                    .put(
                        JSONObject()
                            .put("type", "https")
                            .put("tag", "dns-proxy")
                            .put("server", "1.1.1.1")
                            .put("detour", VPN_TAG),
                    ),
            )
            .put("final", "dns-proxy")
            .put("independent_cache", true)
        val rules = JSONArray()
            .put(JSONObject().put("port", 53).put("action", "hijack-dns"))
            .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
            .put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        val route = JSONObject()
            .put("rules", rules)
            .put("final", VPN_TAG)
            .put("auto_detect_interface", false)
            .put("default_domain_resolver", "dns-direct")
        val singBox = JSONObject()
            .put("log", JSONObject().put("level", "warn").put("timestamp", false))
            .put("inbounds", JSONArray().put(inbound))
            .put("endpoints", JSONArray().put(endpoint))
            .put("outbounds", JSONArray().put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("dns", dns)
            .put("route", route)
        XrayGeneratedConfig(
            singBoxJson = singBox.toString(),
            xrayJson = null,
            socksPort = socksPort,
            username = username,
            password = password,
            memberCount = 1,
            xrayMemberCount = 0,
        )
    }

    internal fun normalizeNetwork(value: String): String {
        val clean = value.trim().lowercase()
        return when {
            clean.startsWith("udp") -> "udp"
            clean.startsWith("tcp") -> "tcp"
            clean.isEmpty() -> "tcp"
            else -> clean
        }
    }

    internal fun normalizeTlsVersion(value: String): String? = when (value.trim().lowercase()) {
        "1.0" -> "1.0"
        "1.1" -> "1.1"
        "1.2" -> "1.2"
        "1.3" -> "1.3"
        else -> null
    }
}
