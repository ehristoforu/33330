package dev.framecraft.app.deploy

import dev.framecraft.app.data.ManagedHost
import okhttp3.CertificatePinner
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class ServerInfo(
    val engine: String = "",
    val version: String = "",
    val uptimeSec: Long = 0,
    val listen: String = "",
    val rawListen: String = "",
    val subnet: String = "",
    val accessCount: Int = 0,
    val deviceCount: Int = 0,
    val publicHost: String = "",
    val tun: String = "",
    val protocols: List<String> = emptyList(),
    val methods: List<String> = emptyList(),
    val capabilities: List<String> = emptyList(),
)

data class ServerLogEntry(
    val time: String = "",
    val level: String = "",
    val message: String = "",
)

data class AccessDevice(
    val id: String = "",
    val ip: String = "",
    val lastSeen: Long = 0L,
)

data class AccessEntry(
    val id: String,
    val label: String,
    val password: String,
    val expiresAt: Long,
    val maxDevices: Int,
    val disabled: Boolean,
    val deviceCount: Int,
    val upBytes: Long,
    val downBytes: Long,
    val protocols: List<String> = emptyList(),
    val methods: List<String> = emptyList(),
    val devices: List<AccessDevice> = emptyList(),
)

object ServerAdminClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun fetchInfo(host: ManagedHost): Result<ServerInfo> = runCatching {
        val obj = JSONObject(request(host, "GET", "/admin/info", null))
        ServerInfo(
            engine = obj.optString("engine"),
            version = obj.optString("version"),
            uptimeSec = obj.optLong("uptimeSec"),
            listen = obj.optString("listen"),
            rawListen = obj.optString("rawListen"),
            subnet = obj.optString("subnet"),
            accessCount = obj.optInt("accessCount"),
            capabilities = obj.optJSONArray("capabilities")?.let { a ->
                List(a.length()) { a.optString(it) }
            } ?: emptyList(),
            deviceCount = obj.optInt("deviceCount"),
            publicHost = obj.optString("publicHost"),
            tun = obj.optString("tun"),
            protocols = obj.stringList("protocols"),
            methods = obj.stringList("methods"),
        )
    }

    fun listAccess(host: ManagedHost): Result<List<AccessEntry>> = runCatching {
        val obj = JSONObject(request(host, "GET", "/admin/access", null))
        val arr = obj.optJSONArray("access") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val devJson = a.optJSONObject("devices")
            val devices = if (devJson == null) emptyList() else devJson.keys().asSequence().mapNotNull { key ->
                val d = devJson.optJSONObject(key) ?: return@mapNotNull null
                AccessDevice(id = key, ip = d.optString("ip"), lastSeen = d.optLong("lastSeen"))
            }.toList()
            AccessEntry(
                id = a.optString("id"),
                label = a.optString("label"),
                password = a.optString("password"),
                expiresAt = a.optLong("expiresAt"),
                maxDevices = a.optInt("maxDevices"),
                disabled = a.optBoolean("disabled"),
                deviceCount = devices.size,
                upBytes = a.optLong("upBytes"),
                downBytes = a.optLong("downBytes"),
                protocols = a.stringList("protocols"),
                methods = a.stringList("methods"),
                devices = devices,
            )
        }
    }

    fun createAccess(
        host: ManagedHost,
        label: String,
        password: String,
        maxDevices: Int = 0,
        protocols: List<String> = emptyList(),
        methods: List<String> = emptyList(),
        days: Int = 0,
    ): Result<Unit> = runCatching {
        val body = JSONObject()
            .put("label", label)
            .put("password", password)
            .put("maxDevices", maxDevices)
        if (days > 0) body.put("expiresAt", System.currentTimeMillis() / 1000L + days.toLong() * 86_400L)
        if (protocols.isNotEmpty()) body.put("protocols", JSONArray(protocols))
        if (methods.isNotEmpty()) body.put("methods", JSONArray(methods))
        request(host, "POST", "/admin/access", body.toString())
        Unit
    }

    fun updateAccess(
        host: ManagedHost,
        id: String,
        disabled: Boolean? = null,
        addDays: Int = 0,
        maxDevices: Int? = null,
        protocols: List<String>? = null,
        methods: List<String>? = null,
        upBytes: Long? = null,
        downBytes: Long? = null,
        label: String? = null,
        password: String? = null,
        expiresAt: Long? = null,
    ): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id)
        if (disabled != null) body.put("disabled", disabled)
        if (addDays > 0) body.put("addDays", addDays)
        if (!label.isNullOrBlank()) body.put("label", label)
        if (!password.isNullOrBlank()) body.put("password", password)
        if (expiresAt != null) body.put("expiresAt", expiresAt)
        if (maxDevices != null) body.put("maxDevices", maxDevices)
        if (protocols != null) body.put("protocols", JSONArray(protocols))
        if (methods != null) body.put("methods", JSONArray(methods))
        if (upBytes != null) body.put("upBytes", upBytes)
        if (downBytes != null) body.put("downBytes", downBytes)
        request(host, "POST", "/admin/access/update", body.toString())
        Unit
    }

    fun deleteAccess(host: ManagedHost, id: String): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id).toString()
        request(host, "POST", "/admin/access/delete", body)
        Unit
    }

    fun generateLink(
        host: ManagedHost,
        password: String,
        name: String,
        invite: String = "",
        protocol: String = "qwdtt",
        method: String = "raw",
        provider: String = "",
        carrier: String = "",
        mode: String = "",
        encPass: String = "",
    ): Result<String> = runCatching {
        val port = host.dtlsPort.takeIf { it > 0 } ?: 56000
        val raw = host.rawPort.takeIf { it > 0 } ?: 56003
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        val q = buildString {
            append("/admin/link?host=").append(enc(host.host))
            append("&port=").append(port)
            append("&raw=").append(raw)
            append("&password=").append(enc(password))
            append("&name=").append(enc(name))
            append("&protocol=").append(enc(protocol))
            append("&method=").append(enc(method))
            if (provider.isNotBlank()) append("&provider=").append(enc(provider))
            if (carrier.isNotBlank()) append("&carrier=").append(enc(carrier))
            if (mode.isNotBlank()) append("&mode=").append(enc(mode))
            if (invite.isNotBlank()) append("&invite=").append(enc(invite))
            if (encPass.isNotBlank()) append("&encPass=").append(enc(encPass))
        }
        val obj = JSONObject(request(host, "GET", q, null))
        obj.optString("uri").ifBlank { error("Сервер не вернул ссылку") }
    }

    fun restartServer(host: ManagedHost): Result<Unit> = runCatching {
        request(host, "POST", "/admin/restart", "{}")
        Unit
    }

    fun fetchLogs(host: ManagedHost, limit: Int = 200, level: String = ""): Result<List<ServerLogEntry>> = runCatching {
        val path = "/admin/logs?limit=$limit" + if (level.isNotBlank()) "&level=$level" else ""
        val obj = JSONObject(request(host, "GET", path, null))
        val arr = obj.optJSONArray("logs") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i) ?: return@mapNotNull null
            ServerLogEntry(e.optString("time"), e.optString("level"), e.optString("message"))
        }
    }

    fun resetDevices(host: ManagedHost, id: String): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id).toString()
        request(host, "POST", "/admin/access/reset-devices", body)
        Unit
    }

    fun removeDevice(host: ManagedHost, id: String, deviceId: String): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id).put("deviceId", deviceId).toString()
        request(host, "POST", "/admin/access/remove-device", body)
        Unit
    }

    private fun JSONObject.stringList(key: String): List<String> {
        val a = optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    }

    private fun request(host: ManagedHost, method: String, path: String, jsonBody: String?): String {
        val canSsh = host.sshPassword.isNotBlank() || host.sshKey.isNotBlank()
        if (canSsh) {
            return requestOverSsh(host, method, path, jsonBody)
        }
        return requestHttps(host, method, path, jsonBody)
    }

    private fun requestOverSsh(host: ManagedHost, method: String, path: String, jsonBody: String?): String {
        val session = SshDeployer.openSession(host)
        try {
            val port = host.adminPort.takeIf { it > 0 } ?: 56002
            val tokenExpr = if (host.adminToken.isNotBlank()) {
                SshDeployer.shell(host.adminToken)
            } else {
                "\$(tr -d '\\r\\n' </etc/framecraft/admin.token 2>/dev/null)"
            }
            val dataFlag = if (jsonBody != null) "-H 'Content-Type: application/json' -d ${SshDeployer.shell(jsonBody)} " else ""
            val cmd = "TOK=$tokenExpr; " +
                "(curl -fsSk -X $method -H \"Authorization: Bearer \$TOK\" $dataFlag https://127.0.0.1:$port$path 2>/dev/null || " +
                "curl -fsS -X $method -H \"Authorization: Bearer \$TOK\" $dataFlag http://127.0.0.1:$port$path)"
            val resp = SshDeployer.exec(session, cmd).trim()
            if (resp.isBlank()) error("Пустой ответ от Admin API (проверьте, запущен ли framecraft-server)")
            return resp
        } finally {
            runCatching { session.disconnect() }
        }
    }

    private fun requestHttps(host: ManagedHost, method: String, path: String, jsonBody: String?): String {
        val port = host.adminPort.takeIf { it > 0 } ?: 56002
        require(host.adminToken.isNotBlank()) { "Требуются Admin token или SSH-подключение" }
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
        if (host.adminPin.isNotBlank()) {
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
            builder.sslSocketFactory(ssl.socketFactory, tm)
            builder.hostnameVerifier { _, _ -> true }
            builder.certificatePinner(CertificatePinner.Builder().add(host.host, host.adminPin).build())
        }
        val client = builder.build()
        val req = Request.Builder()
            .url("https://${host.host}:$port$path")
            .header("Authorization", "Bearer ${host.adminToken}")
            .method(method, jsonBody?.toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $body")
            return body
        }
    }
}
