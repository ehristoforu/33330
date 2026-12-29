package dev.framecraft.app.connect

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object RiseupClient {
    const val PROVIDER_URL = "https://riseup.net/provider.json"
    private const val CACHE_TTL_MS = 6L * 60 * 60 * 1000
    private const val MAX_GATEWAYS = 4
    private const val MAX_ATTEMPTS = 8
    private val lock = Any()

    data class Provider(
        val apiUri: String,
        val apiVersion: String,
        val caCertUri: String,
        val caFingerprint: String,
    )

    data class TransportInfo(
        val type: String,
        val protocols: List<String>,
        val ports: List<Int>,
        val options: Map<String, String>,
    )

    data class Gateway(
        val host: String,
        val ip: String,
        val location: String,
        val locationName: String,
        val transports: List<TransportInfo>,
    )

    data class Service(
        val gateways: List<Gateway>,
        val locations: Map<String, String>,
    )

    data class OpenVpnDefaults(
        val cipher: String,
        val dataCiphers: List<String>,
        val auth: String,
        val tlsVersionMin: String,
    )

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun ensure(context: Context, force: Boolean = false): Result<ModeSecrets.RiseupCache> = synchronized(lock) {
        val cached = ModeSecrets.loadRiseupCache(context)
        val fresh = cached != null && !force && System.currentTimeMillis() - cached.fetchedAtMs < CACHE_TTL_MS
        if (fresh) return Result.success(cached!!)
        refresh(context).recoverCatching { error -> cached ?: throw error }
    }

    fun refresh(context: Context): Result<ModeSecrets.RiseupCache> = runCatching {
        val provider = parseProvider(getText(PROVIDER_URL))
        val caPem = getText(provider.caCertUri)
        if (!verifyCaFingerprint(caPem, provider.caFingerprint)) {
            error("Riseup: отпечаток CA не совпадает")
        }
        val pinned = pinnedClient(caPem)
        val base = provider.apiUri.trimEnd('/')
        val eipPath = if (provider.apiVersion == "5") "/api/5/service" else "/3/config/eip-service.json"
        val eipJson = getText(pinned, base + eipPath)
        val service = parseEipService(eipJson)
        if (service.gateways.isEmpty()) error("Riseup: нет шлюзов")
        val certPath = if (provider.apiVersion == "5") "/api/5/openvpn/cert" else "/3/cert"
        val clientPem = fetchClientCert(pinned, base + certPath)
        if (!clientPem.contains("BEGIN CERTIFICATE") || !clientPem.contains("PRIVATE KEY")) {
            error("Riseup: сертификат клиента не получен")
        }
        val cache = ModeSecrets.RiseupCache(
            caPem = caPem,
            clientPem = clientPem,
            eipJson = eipJson,
            fetchedAtMs = System.currentTimeMillis(),
        )
        ModeSecrets.saveRiseupCache(context, cache)
        cache
    }

    fun attempts(cache: ModeSecrets.RiseupCache, settings: dev.framecraft.app.data.AppSettings): List<OpenVpnAttempt> =
        buildAttempts(cache.eipJson, cache.caPem, cache.clientPem, settings.riseupTransport)

    internal fun parseProvider(text: String): Provider {
        val obj = JSONObject(text)
        val apiUri = obj.optString("api_uri").trim()
        if (apiUri.isBlank()) error("provider.json: нет api_uri")
        val services = obj.optJSONArray("services") ?: JSONArray()
        val names = (0 until services.length()).map { services.optString(it).trim().lowercase() }
        if (names.isNotEmpty() && "openvpn" !in names) error("provider.json: OpenVPN не поддерживается")
        val caUri = obj.optString("ca_cert_uri").trim()
        if (caUri.isBlank()) error("provider.json: нет ca_cert_uri")
        val fingerprint = obj.optString("ca_cert_fingerprint").trim()
        if (!fingerprint.startsWith("SHA256:", ignoreCase = true)) error("provider.json: нет отпечатка CA")
        return Provider(
            apiUri = apiUri,
            apiVersion = obj.optString("api_version", "3").trim().ifBlank { "3" },
            caCertUri = caUri,
            caFingerprint = fingerprint.substringAfter(':').replace(":", "").lowercase(),
        )
    }

    internal fun verifyCaFingerprint(caPem: String, expectedHex: String): Boolean {
        val cert = firstCertificate(caPem) ?: return false
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val hex = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return hex.equals(expectedHex.replace(":", "").trim(), ignoreCase = true)
    }

    internal fun parseEipService(json: String): Service {
        val root = JSONObject(json)
        val locations = LinkedHashMap<String, String>()
        root.optJSONObject("locations")?.let { locs ->
            for (key in locs.keys()) {
                val value = locs.opt(key)
                val name = when (value) {
                    is JSONObject -> value.optString("name").trim().ifBlank { value.optString("country_code").trim() }
                    is String -> value.trim()
                    else -> ""
                }
                locations[key] = name.ifBlank { key }
            }
        }
        val gateways = ArrayList<Gateway>()
        val array = root.optJSONArray("gateways") ?: JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val host = item.optString("host").trim()
            val ip = item.optString("ip_address").trim()
            if (host.isBlank() && ip.isBlank()) continue
            val location = item.optString("location").trim()
            val transports = ArrayList<TransportInfo>()
            val caps = item.optJSONObject("capabilities")?.optJSONArray("transport") ?: JSONArray()
            for (j in 0 until caps.length()) {
                val t = caps.optJSONObject(j) ?: continue
                val type = t.optString("type").trim().lowercase()
                if (type.isBlank()) continue
                val protocols = stringList(t.optJSONArray("protocols")).map { it.lowercase() }
                val ports = stringList(t.optJSONArray("ports")).mapNotNull { it.toIntOrNull() }.filter { it in 1..65535 }
                val options = LinkedHashMap<String, String>()
                t.optJSONObject("options")?.let { opts ->
                    for (key in opts.keys()) options[key] = opts.optString(key)
                }
                transports += TransportInfo(type, protocols, ports, options)
            }
            gateways += Gateway(host, ip, location, locations[location].orEmpty().ifBlank { location }, transports)
        }
        return Service(gateways, locations)
    }

    internal fun parseOpenVpnDefaults(eipJson: String): OpenVpnDefaults {
        val cfg = runCatching { JSONObject(eipJson).optJSONObject("openvpn_configuration") }.getOrNull() ?: JSONObject()
        val cipher = cfg.optString("cipher").trim().uppercase()
        val ciphers = cfg.optString("data-ciphers").split(':').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val auth = cfg.optString("auth").trim().uppercase().ifBlank { "SHA512" }
        val tlsMin = cfg.optString("tls-version-min").trim().ifBlank { "1.2" }
        return OpenVpnDefaults(
            cipher = cipher.ifBlank { ciphers.firstOrNull().orEmpty() },
            dataCiphers = ciphers.ifEmpty { listOfNotNull(cipher.takeIf { it.isNotBlank() }) },
            auth = auth,
            tlsVersionMin = tlsMin,
        )
    }

    internal fun buildAttempts(eipJson: String, caPem: String, clientPem: String, transportMode: String): List<OpenVpnAttempt> {
        val service = parseEipService(eipJson)
        val defaults = parseOpenVpnDefaults(eipJson)
        val clientCert = PemBlocks.joinCerts(clientPem)
        val clientKey = PemBlocks.joinKeys(clientPem)
        val mode = BaseModeCatalog.normalizeRiseupTransport(transportMode)
        val out = ArrayList<OpenVpnAttempt>()
        val gateways = service.gateways
            .filter { it.transports.isNotEmpty() }
            .sortedByDescending { gw -> gw.transports.count { it.type == "obfs4" || it.type == "openvpn" } }
        for (gateway in gateways.take(MAX_GATEWAYS)) {
            val host = gateway.ip.ifBlank { gateway.host }
            if (mode != "obfs4") {
                gateway.transports.filter { it.type == "openvpn" }.forEach { transport ->
                    val port = preferredPort(transport.ports)
                    if (port <= 0) return@forEach
                    val protocols = transport.protocols.ifEmpty { listOf("udp", "tcp") }
                        .sortedBy { if (it.startsWith("udp")) 0 else 1 }
                    for (protocol in protocols) {
                        out += OpenVpnAttempt(
                            OpenVpnProfile(
                                server = host,
                                port = port,
                                network = OpenVpnConfigBuilder.normalizeNetwork(protocol),
                                cipher = defaults.cipher,
                                dataCiphers = defaults.dataCiphers,
                                auth = defaults.auth,
                                tlsVersionMin = defaults.tlsVersionMin,
                                caPem = caPem,
                                clientCertPem = clientCert,
                                clientKeyPem = clientKey,
                                label = gateway.locationName.ifBlank { gateway.host },
                            ),
                        )
                    }
                }
            }
            if (mode != "direct") {
                gateway.transports.filter { it.type == "obfs4" }.forEach { transport ->
                    val cert = transport.options["cert"].orEmpty().trim()
                    val port = preferredPort(transport.ports)
                    if (cert.isBlank() || port <= 0) return@forEach
                    out += OpenVpnAttempt(
                        profile = OpenVpnProfile(
                            server = "127.0.0.1",
                            port = 1,
                            network = "udp",
                            cipher = defaults.cipher,
                            dataCiphers = defaults.dataCiphers,
                            auth = defaults.auth,
                            tlsVersionMin = defaults.tlsVersionMin,
                            caPem = caPem,
                            clientCertPem = clientCert,
                            clientKeyPem = clientKey,
                            label = gateway.locationName.ifBlank { gateway.host },
                        ),
                        obfs = Obfs4Remote(remoteIp = host, remotePort = port, cert = cert),
                    )
                }
            }
            if (out.size >= MAX_ATTEMPTS) break
        }
        return out.distinctBy {
            "${it.profile.server}|${it.profile.port}|${it.profile.network}|${it.obfs?.cert.orEmpty()}"
        }.take(MAX_ATTEMPTS)
    }

    private fun preferredPort(ports: List<Int>): Int {
        if (ports.isEmpty()) return 443
        val preferred = listOf(443, 53, 1194, 80, 1701, 4500)
        for (port in preferred) if (port in ports) return port
        return ports.first()
    }

    private fun stringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val value = array.opt(i)
            when (value) {
                null -> null
                is JSONObject -> null
                else -> value.toString().trim()
            }
        }.filter { it.isNotEmpty() }
    }

    private fun getText(url: String): String = getText(http, url)

    private fun getText(client: OkHttpClient, url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "FrameCraft").build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun fetchClientCert(client: OkHttpClient, url: String): String {
        val post = Request.Builder()
            .url(url)
            .header("User-Agent", "FrameCraft")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        client.newCall(post).execute().use { resp ->
            if (resp.isSuccessful) return resp.body?.string().orEmpty()
            if (resp.code != 404 && resp.code != 405) error("cert HTTP ${resp.code}")
        }
        val get = Request.Builder().url(url).header("User-Agent", "FrameCraft").build()
        client.newCall(get).execute().use { resp ->
            if (!resp.isSuccessful) error("cert HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun firstCertificate(pem: String): X509Certificate? = runCatching {
        val factory = CertificateFactory.getInstance("X.509")
        factory.generateCertificate(ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8))) as X509Certificate
    }.getOrNull()

    private fun pinnedClient(caPem: String): OkHttpClient {
        val factory = CertificateFactory.getInstance("X.509")
        val certs = factory.generateCertificates(ByteArrayInputStream(caPem.toByteArray(Charsets.UTF_8)))
        if (certs.isEmpty()) error("Riseup: пустой CA")
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        certs.forEachIndexed { index, cert -> store.setCertificateEntry("ca-$index", cert) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(store)
        val manager = tmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: error("Riseup: нет trust manager")
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(manager), null)
        return OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, manager)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }
}
