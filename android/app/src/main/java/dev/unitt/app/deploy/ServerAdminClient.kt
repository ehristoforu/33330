package dev.unitt.app.deploy

import dev.unitt.app.data.ManagedHost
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
    val capabilities: List<String> = emptyList(),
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
)

/**
 * Talks to `unitt-server` Admin API either directly via HTTPS (with TLS pin)
 * or by tunnelling the request over SSH to `127.0.0.1:adminPort`.
 */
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
        )
    }

    fun listAccess(host: ManagedHost): Result<List<AccessEntry>> = runCatching {
        val obj = JSONObject(request(host, "GET", "/admin/access", null))
        val arr = obj.optJSONArray("access") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val devs = a.optJSONObject("devices")
            AccessEntry(
                id = a.optString("id"),
                label = a.optString("label"),
                password = a.optString("password"),
                expiresAt = a.optLong("expiresAt"),
                maxDevices = a.optInt("maxDevices"),
                disabled = a.optBoolean("disabled"),
                deviceCount = devs?.length() ?: 0,
                upBytes = a.optLong("upBytes"),
                downBytes = a.optLong("downBytes"),
            )
        }
    }

    fun createAccess(host: ManagedHost, label: String, password: String, maxDevices: Int = 0): Result<Unit> = runCatching {
        val body = JSONObject()
            .put("label", label)
            .put("password", password)
            .put("maxDevices", maxDevices)
            .toString()
        request(host, "POST", "/admin/access", body)
        Unit
    }

    fun updateAccess(
        host: ManagedHost,
        id: String,
        disabled: Boolean? = null,
        addDays: Int = 0,
        maxDevices: Int? = null,
    ): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id)
        if (disabled != null) body.put("disabled", disabled)
        if (addDays > 0) body.put("addDays", addDays)
        if (maxDevices != null) body.put("maxDevices", maxDevices)
        request(host, "POST", "/admin/access/update", body.toString())
        Unit
    }

    fun deleteAccess(host: ManagedHost, id: String): Result<Unit> = runCatching {
        val body = JSONObject().put("id", id).toString()
        request(host, "POST", "/admin/access/delete", body)
        Unit
    }

    fun generateLink(host: ManagedHost, password: String, name: String, invite: String = ""): Result<String> = runCatching {
        val port = host.dtlsPort.takeIf { it > 0 } ?: 56000
        val raw = host.rawPort.takeIf { it > 0 } ?: 56003
        val q = buildString {
            append("/admin/link?host=").append(java.net.URLEncoder.encode(host.host, "UTF-8"))
            append("&port=").append(port)
            append("&raw=").append(raw)
            append("&password=").append(java.net.URLEncoder.encode(password, "UTF-8"))
            append("&name=").append(java.net.URLEncoder.encode(name, "UTF-8"))
            if (invite.isNotBlank()) append("&invite=").append(java.net.URLEncoder.encode(invite, "UTF-8"))
        }
        val obj = JSONObject(request(host, "GET", q, null))
        obj.optString("uri").ifBlank { error("Сервер не вернул ссылку") }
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
                "\$(tr -d '\\r\\n' </etc/unitt/admin.token 2>/dev/null)"
            }
            val dataFlag = if (jsonBody != null) "-H 'Content-Type: application/json' -d ${SshDeployer.shell(jsonBody)} " else ""
            val cmd = "TOK=$tokenExpr; " +
                "(curl -fsSk -X $method -H \"Authorization: Bearer \$TOK\" $dataFlag https://127.0.0.1:$port$path 2>/dev/null || " +
                "curl -fsS -X $method -H \"Authorization: Bearer \$TOK\" $dataFlag http://127.0.0.1:$port$path)"
            val resp = SshDeployer.exec(session, cmd).trim()
            if (resp.isBlank()) error("Пустой ответ от Admin API (проверьте, запущен ли unitt-server)")
            return resp
        } finally {
            runCatching { session.disconnect() }
        }
    }

    private fun requestHttps(host: ManagedHost, method: String, path: String, jsonBody: String?): String {
        val port = host.adminPort.takeIf { it > 0 } ?: 56002
        require(host.adminToken.isNotBlank()) { "Требуется Admin token или SSH-доступ" }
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
