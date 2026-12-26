package dev.framecraft.app.connect

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ProtonServersResponse(
    val servers: List<ProtonServer>,
    val sessionJson: String,
)

data class ProtonCertificateResponse(
    val certificate: String,
    val sessionJson: String,
)

class ProtonApiException(
    message: String,
    val code: Int = 0,
    val auth: Boolean = false,
) : IOException(message)

object ProtonClient {
    const val API_BASE = "https://warp-api.cfd"
    const val SESSION_LIFETIME_MS = 24L * 60L * 60L * 1000L
    private const val ERRORS_KEEP = 160
    private const val CONFLICT_CODE = 2500
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun createSession(): Result<String> = runCatching {
        val root = post("/api/proton/session", JSONObject())
        val session = root.optJSONObject("session") ?: error("ответ без сессии")
        if (session.length() == 0) error("пустая сессия")
        session.toString()
    }

    fun fetchServers(sessionJson: String): Result<ProtonServersResponse> = runCatching {
        val body = JSONObject().put("session", sessionObject(sessionJson))
        val root = post("/api/proton/servers", body)
        val servers = ProtonServer.parseList(root.optJSONArray("servers"))
        if (servers.isEmpty()) error("список серверов пуст")
        ProtonServersResponse(servers, updatedSession(root, sessionJson))
    }

    fun registerCertificate(sessionJson: String, pemPublicKey: String): Result<ProtonCertificateResponse> = runCatching {
        val body = JSONObject()
            .put("session", sessionObject(sessionJson))
            .put("clientPublicKey", pemPublicKey)
            .put("persistent", true)
        val root = post("/api/proton/certificate", body)
        val cert = root.optJSONObject("certificate")?.optString("value", "").orEmpty()
        if (cert.isBlank()) error("ответ без сертификата")
        ProtonCertificateResponse(cert, updatedSession(root, sessionJson))
    }

    internal fun isConflict(error: Throwable?): Boolean {
        val api = error as? ProtonApiException ?: return false
        if (api.code == CONFLICT_CODE) return true
        val text = api.message.orEmpty().lowercase()
        return text.contains("fingerprint") && text.contains("conflict")
    }

    internal fun isAuth(error: Throwable?): Boolean = (error as? ProtonApiException)?.auth == true

    private fun updatedSession(root: JSONObject, fallback: String): String {
        val next = root.optJSONObject("session") ?: return fallback
        return if (next.length() > 0) next.toString() else fallback
    }

    private fun sessionObject(sessionJson: String): JSONObject =
        runCatching { JSONObject(sessionJson) }.getOrElse { error("кэш сессии повреждён") }

    private fun post(path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(API_BASE + path)
            .header("User-Agent", "FrameCraft/Proton")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        val text = http.newCall(request).execute().use { response ->
            val content = response.body?.string().orEmpty()
            val root = runCatching { JSONObject(content) }.getOrNull()
            if (root == null) {
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                throw IOException("некорректный ответ сервера")
            }
            if (!root.optBoolean("ok", false)) {
                val rawMessage = root.optString("error", "").trim().take(ERRORS_KEEP)
                val message = rawMessage.ifBlank { "сервер отклонил запрос" }
                val lower = rawMessage.lowercase()
                val auth = lower.contains("token") || lower.contains("session") ||
                    response.code == 401 || response.code == 403
                throw ProtonApiException(message, root.optInt("code", 0), auth)
            }
            root.toString()
        }
        return JSONObject(text)
    }
}
