package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.util.Base64
import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal fun adminPinnedClient(pin: String): OkHttpClient {
    require(pin.startsWith("sha256/") && pin.length > 10) { UiText.get(R.string.ui_otpechatok_admin_paneli_ne_sohranen_obnovite_ser) }
    val expected = Base64.decode(pin.removePrefix("sha256/"), Base64.DEFAULT)
    val trust = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("Client certificates are not accepted")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = chain?.firstOrNull() ?: throw CertificateException("Server certificate is missing")
            val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            if (!MessageDigest.isEqual(expected, actual)) throw CertificateException(UiText.get(R.string.ui_sertifikat_servera_ne_sovpadaet_s_sohranennym))
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trust), null) }
    return OkHttpClient.Builder().sslSocketFactory(ctx.socketFactory, trust)
        .hostnameVerifier { _, _ -> true }
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).writeTimeout(12, TimeUnit.SECONDS).build()
}

private fun adminQwdttHttp(h: ManagedHost, base: String, path: String, form: Map<String, String>?, json: JSONObject?) {
    val client = adminPinnedClient(h.adminPin)
    val builder = Request.Builder().url(base + path).header("Authorization", "Bearer " + h.adminToken)
    when {
        json != null -> builder.post(json.toString().toRequestBody("application/json".toMediaType()))
        form != null -> builder.post(FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build())
        else -> builder.get()
    }
    client.newCall(builder.build()).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val error = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty()
            throw IllegalStateException(error.ifBlank { "HTTP ${resp.code}" })
        }
    }
}

private fun adminQwdttGet(h: ManagedHost, base: String, path: String): JSONObject {
    val client = adminPinnedClient(h.adminPin)
    val req = Request.Builder().url(base + path).header("Authorization", "Bearer " + h.adminToken).get().build()
    client.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw IllegalStateException(text.take(200).ifBlank { "HTTP ${resp.code}" })
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }
}

internal fun adminQwdttCall(h: ManagedHost, path: String, form: Map<String, String>?) {
    if (h.kind == DeployKinds.MRTT) {
        val ssh = DeploySsh.connect(h)
        try {
            val local = ssh.setPortForwardingL("127.0.0.1", 0, "127.0.0.1", h.adminPort)
            adminQwdttHttp(h, "https://127.0.0.1:$local", path, form, null)
        } finally {
            runCatching { ssh.disconnect() }
        }
    } else {
        val host = if (h.host.contains(':') && !h.host.startsWith("[")) "[${h.host}]" else h.host
        if (form == null) {
            adminQwdttGet(h, "https://$host:${h.adminPort}", path)
            Unit
        } else {
            adminQwdttHttp(h, "https://$host:${h.adminPort}", path, form, null)
        }
    }
}

private fun adminParseQwdtt(o: JSONObject) = ManagedClient(
    id = o.optString("password"),
    password = o.optString("password"),
    label = o.optString("label"),
    hashes = o.optString("vk_hash"),
    maxDevices = o.optInt("max_devices", 1),
    devices = o.optInt("active_devices", o.optJSONArray("device_ids")?.length() ?: 0),
    expiresAt = o.optLong("expires_at", 0),
    disabled = o.optBoolean("is_deactivated", false),
    upBytes = o.optLong("up_bytes", 0),
    downBytes = o.optLong("down_bytes", 0),
    diagKey = o.optString("diag_key"),
    rawPort = o.optInt("raw_port", 0),
    directPort = o.optInt("direct_port", 0),
    detail = o.optJSONArray("device_ids")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }.orEmpty(),
)

internal fun adminQwdttList(h: ManagedHost): List<ManagedClient> {
    val get = { base: String ->
        val obj = adminQwdttGet(h, base, "/admin/passwords")
        val arr = obj.optJSONArray("passwords") ?: JSONArray()
        (0 until arr.length()).map { adminParseQwdtt(arr.getJSONObject(it)) }
    }
    if (h.kind == DeployKinds.MRTT) {
        val ssh = DeploySsh.connect(h)
        try {
            val local = ssh.setPortForwardingL("127.0.0.1", 0, "127.0.0.1", h.adminPort)
            return get("https://127.0.0.1:$local")
        } finally {
            runCatching { ssh.disconnect() }
        }
    }
    val host = if (h.host.contains(':') && !h.host.startsWith("[")) "[${h.host}]" else h.host
    return get("https://$host:${h.adminPort}")
}
