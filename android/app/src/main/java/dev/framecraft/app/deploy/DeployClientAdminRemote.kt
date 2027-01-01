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

private const val FREETURN_SCRIPT = "/opt/free-turn-proxy/install-framecraft.sh"

internal suspend fun adminWdttCall(h: ManagedHost, args: List<String>): JSONObject {
    val payload = JSONObject().put("main_password", h.password).put("args", JSONArray(args)).toString() + "\n"
    val sudoPass = h.sudoPassword.ifBlank { h.sshPassword }
    val ssh = DeploySsh.connect(h)
    try {
        val command = DeployProtocol.rootStdinCommand(
            "/usr/local/bin/wdtt-server admin --config-dir /etc/wdtt --request-stdin",
            sudoPass,
        )
        val result = DeploySsh.execStdin(ssh, command, DeployProtocol.stdinPayload(sudoPass, payload), 60_000)
        val line = result.second.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{") && it.endsWith("}") }
            ?: throw IllegalStateException(result.second.takeLast(300).ifBlank { UiText.get(R.string.ui_server_ne_vernul_otvet) })
        val json = JSONObject(line)
        if (!json.optBoolean("ok", false)) {
            val raw = json.optString("message", line)
            val lower = raw.lowercase()
            throw IllegalStateException(when {
                "no_passwords_json" in lower -> UiText.get(R.string.ui_na_servere_ne_naydena_baza_wdtt_plus)
                "admin_socket_unavailable" in lower -> UiText.get(R.string.ui_server_ne_podderzhivaet_upravlenie_bez_perezapus)
                "main_password" in lower || "unauthorized" in lower -> UiText.get(R.string.ui_glavnyy_parol_ne_podhodit)
                else -> raw.take(300)
            })
        }
        return json
    } finally {
        runCatching { ssh.disconnect() }
    }
}

internal suspend fun adminWdttList(h: ManagedHost): List<ManagedClient> {
    val json = adminWdttCall(h, listOf("list"))
    val items = json.optJSONArray("passwords") ?: JSONArray()
    return (0 until items.length()).map {
        val o = items.getJSONObject(it)
        val status = o.optString("status")
        ManagedClient(
            id = o.optString("password"),
            password = o.optString("password"),
            label = o.optString("label"),
            hashes = o.optString("vk_hash"),
            devices = if (o.optString("device_id").isNotBlank()) 1 else 0,
            expiresAt = o.optLong("expires_at", 0),
            disabled = status == "deactivated" || status.startsWith("expired"),
            upBytes = o.optLong("up_bytes", 0),
            downBytes = o.optLong("down_bytes", 0),
            detail = listOf(
                o.optString("ports"),
                o.optString("device_name"),
                o.optString("device_ip"),
            ).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }
}

internal suspend fun adminFreeturnCall(h: ManagedHost, args: List<String>): JSONObject {
    val command = (listOf("bash", FREETURN_SCRIPT) + args).joinToString(" ") { DeployKinds.quote(it) }
    val sudoPass = h.sudoPassword.ifBlank { h.sshPassword }
    val ssh = DeploySsh.connect(h)
    try {
        val result = DeploySsh.exec(ssh, command, 120_000, sudoPass, root = true)
        val finalOut = result.second
        val answer = finalOut.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{\"proto\"") }
            ?: throw IllegalStateException(finalOut.takeLast(300).ifBlank { UiText.get(R.string.ui_skript_freeturn_ne_vernul_otvet) })
        val json = JSONObject(answer)
        if (json.optString("result") != "ok") throw IllegalStateException(json.optString("msg").ifBlank { json.optString("code") })
        return json.optJSONObject("data") ?: JSONObject()
    } finally {
        runCatching { ssh.disconnect() }
    }
}

internal suspend fun adminFreeturnList(h: ManagedHost): List<ManagedClient> {
    val arr = adminFreeturnCall(h, listOf("client-list")).optJSONArray("clients") ?: JSONArray()
    return (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        val name = o.optString("name")
        ManagedClient(
            id = name,
            label = name,
            detail = listOf(o.optString("ip"), if (o.optBoolean("self")) UiText.get(R.string.ui_vladelets) else "").filter { it.isNotBlank() }.joinToString(" · "),
        )
    }
}
