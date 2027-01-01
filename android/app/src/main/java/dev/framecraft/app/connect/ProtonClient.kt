package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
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
    private const val MAX_ATTEMPTS = 3
    private const val RETRY_DELAY_MS = 350L
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ProtonDns)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun createSession(): Result<String> = runCatching {
        val root = post("/api/proton/session", JSONObject())
        if (!root.has("session") || root.isNull("session")) error(UiText.get(R.string.ui_otvet_bez_sessii))
        encodeSessionValue(root.opt("session") ?: error(UiText.get(R.string.ui_otvet_bez_sessii)))
    }

    fun fetchServers(sessionJson: String): Result<ProtonServersResponse> = runCatching {
        val body = JSONObject().put("session", sessionValue(sessionJson))
        val root = post("/api/proton/servers", body)
        val servers = ProtonServer.parseList(root.optJSONArray("servers"))
        if (servers.isEmpty()) error(UiText.get(R.string.ui_spisok_serverov_pust))
        ProtonServersResponse(servers, updatedSession(root, sessionJson))
    }

    fun registerCertificate(sessionJson: String, pemPublicKey: String): Result<ProtonCertificateResponse> = runCatching {
        val body = JSONObject()
            .put("session", sessionValue(sessionJson))
            .put("clientPublicKey", pemPublicKey)
            .put("persistent", true)
        val root = post("/api/proton/certificate", body)
        val cert = root.optJSONObject("certificate")?.optString("value", "").orEmpty()
        if (cert.isBlank()) error(UiText.get(R.string.ui_otvet_bez_sertifikata))
        ProtonCertificateResponse(cert, updatedSession(root, sessionJson))
    }

    internal fun isConflict(error: Throwable?): Boolean {
        val api = error as? ProtonApiException ?: return false
        if (api.code == CONFLICT_CODE || api.code == 409) return true
        val text = api.message.orEmpty().lowercase()
        return text.contains("fingerprint") && text.contains("conflict")
    }

    internal fun isAuth(error: Throwable?): Boolean = (error as? ProtonApiException)?.auth == true

    internal fun parseSessionValue(sessionJson: String): Any {
        val trimmed = sessionJson.trim()
        if (trimmed.isEmpty()) error(UiText.get(R.string.ui_kesh_sessii_povrezhden))
        val parsed = runCatching { JSONTokener(trimmed).nextValue() }.getOrNull()
        return when {
            parsed == null -> trimmed
            parsed === JSONObject.NULL -> error(UiText.get(R.string.ui_pustaya_sessiya))
            parsed is JSONObject -> parsed.takeIf { it.length() > 0 } ?: error(UiText.get(R.string.ui_pustaya_sessiya))
            parsed is String -> parsed.takeIf { it.isNotBlank() } ?: error(UiText.get(R.string.ui_pustaya_sessiya))
            parsed is JSONArray || parsed is Number || parsed is Boolean -> parsed
            else -> trimmed
        }
    }

    internal fun encodeSessionValue(value: Any): String = when {
        value === JSONObject.NULL -> error(UiText.get(R.string.ui_pustaya_sessiya))
        value is String -> value.takeIf { it.isNotBlank() }?.let { JSONObject.quote(it) } ?: error(UiText.get(R.string.ui_pustaya_sessiya))
        value is JSONObject -> value.takeIf { it.length() > 0 }?.toString() ?: error(UiText.get(R.string.ui_pustaya_sessiya))
        value is JSONArray -> value.toString()
        value is Number || value is Boolean -> value.toString()
        else -> error(UiText.get(R.string.ui_nepodderzhivaemyy_format_sessii))
    }

    private fun sessionValue(sessionJson: String): Any = parseSessionValue(sessionJson)

    private fun updatedSession(root: JSONObject, fallback: String): String {
        if (!root.has("session") || root.isNull("session")) return fallback
        val next = root.opt("session") ?: return fallback
        return runCatching { encodeSessionValue(next) }.getOrDefault(fallback)
    }

    private fun post(path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(API_BASE + path)
            .header("User-Agent", "FrameCraft/Proton")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        var lastError: IOException? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            if (attempt > 1) {
                runCatching { http.connectionPool.evictAll() }
                try {
                    Thread.sleep(RETRY_DELAY_MS * (attempt - 1))
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException(UiText.get(R.string.ui_zapros_prervan), interrupted)
                }
            }
            val response = try {
                http.newCall(request).execute().use { result -> result.code to result.body?.string().orEmpty() }
            } catch (error: IOException) {
                lastError = error
                if (attempt == MAX_ATTEMPTS) throw error
                continue
            }
            if (isRetryableHttp(response.first) && attempt < MAX_ATTEMPTS) continue
            return parseResponse(response.first, response.second)
        }
        throw lastError ?: IOException(UiText.get(R.string.ui_set_nedostupna))
    }

    private fun parseResponse(code: Int, content: String): JSONObject {
        val root = runCatching { JSONObject(content) }.getOrNull()
        if (code == 401 || code == 403) {
            throw ProtonApiException(root?.optString("error").orEmpty().ifBlank { UiText.get(R.string.ui_trebuetsya_novaya_sessiya) }, code, true)
        }
        if (code == 409) {
            throw ProtonApiException(root?.optString("error").orEmpty().ifBlank { "fingerprint conflict" }, 409, false)
        }
        if (root == null) {
            if (code !in 200..299) throw ProtonApiException("HTTP $code", code, false)
            throw ProtonApiException(UiText.get(R.string.ui_nekorrektnyy_otvet_servera), code, false)
        }
        if (!root.optBoolean("ok", false)) {
            val rawMessage = root.optString("error", "").trim().take(ERRORS_KEEP)
            val message = rawMessage.ifBlank { UiText.get(R.string.ui_server_otklonil_zapros) }
            val lower = rawMessage.lowercase()
            val auth = lower.contains("token") || lower.contains("session") || code == 401 || code == 403
            throw ProtonApiException(message, root.optInt("code", 0), auth)
        }
        if (code !in 200..299) throw ProtonApiException("HTTP $code", code, false)
        return root
    }

    private fun isRetryableHttp(code: Int): Boolean =
        code == 408 || code == 429 || code == 502 || code == 503 || code == 504 || code in 520..526

    private object ProtonDns : Dns {
        private val fallback = DohFailover(
            listOf(
                DohProvider("cloudflare", "Cloudflare", "https://1.1.1.1/dns-query"),
                DohProvider("google", "Google", "https://8.8.8.8/resolve"),
                DohProvider("quad9", "Quad9", "https://9.9.9.9/dns-query"),
            ),
        )

        override fun lookup(hostname: String): List<InetAddress> {
            val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrNull().orEmpty().filterNot(::spoofed)
            if (system.isNotEmpty()) return system
            val resolved = fallback.resolveAll(hostname).getOrNull().orEmpty().mapNotNull { answer ->
                runCatching { InetAddress.getByName(answer.address) }.getOrNull()
            }.filterNot(::spoofed)
            if (resolved.isNotEmpty()) return resolved
            throw UnknownHostException(UiText.get(R.string.ui_ne_udalos_opredelit, hostname))
        }

        private fun spoofed(address: InetAddress): Boolean =
            address.isAnyLocalAddress || address.isLoopbackAddress || address.address.all { it == 0.toByte() }
    }
}
