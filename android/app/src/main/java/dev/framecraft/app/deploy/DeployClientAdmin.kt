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

data class ManagedClient(
    val id: String = "",
    val password: String = "",
    val label: String = "",
    val hashes: String = "",
    val maxDevices: Int = 0,
    val devices: Int = 0,
    val expiresAt: Long = 0,
    val disabled: Boolean = false,
    val upBytes: Long = 0,
    val downBytes: Long = 0,
    val diagKey: String = "",
    val rawPort: Int = 0,
    val directPort: Int = 0,
    val detail: String = "",
    val link: String = "",
) {
    val title: String get() = label.ifBlank { password.ifBlank { id } }
}

data class ServerPanelInfo(
    val title: String,
    val url: String,
    val login: String = "",
    val password: String = "",
    val notes: String = "",
)

object DeployAdmin {
    private const val FREETURN_SCRIPT = "/opt/free-turn-proxy/install-framecraft.sh"

    fun panelInfo(h: ManagedHost): ServerPanelInfo? = when (h.kind) {
        DeployKinds.CSQTT -> ServerPanelInfo(
            title = UiText.get(R.string.ui_panel_csqtt),
            url = DeployKinds.csqttPanelUrl(h),
            login = DeployKinds.extraString(h, "webUser", "admin"),
            password = DeployKinds.extraString(h, "webSecret"),
            notes = UiText.get(R.string.ui_login_i_parol_paneli_sekretnyy_put, DeployKinds.extraString(h, "secretPath")),
        )
        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> {
            val url = DeployKinds.extraString(h, "panelUrl")
            if (url.isBlank()) null else ServerPanelInfo(
                title = UiText.get(R.string.ui_panel_openflux),
                url = if (url.startsWith("http")) url else "https://$url",
                login = "admin",
                password = h.adminToken,
                notes = UiText.get(R.string.ui_bearer_token_administratora),
            )
        }
        else -> null
    }

    fun available(h: ManagedHost): Boolean = when (h.kind) {
        DeployKinds.QWDTT -> h.installed && h.adminPin.startsWith("sha256/") && h.adminToken.isNotBlank()
        DeployKinds.MRTT -> h.installed && h.adminPin.startsWith("sha256/") && h.adminToken.isNotBlank()
        DeployKinds.WDTT_PLUS -> h.installed && h.hostPin.isNotBlank() && h.password.isNotBlank()
        DeployKinds.FREETURN -> h.installed && h.hostPin.isNotBlank()
        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> h.installed && h.adminToken.isNotBlank()
        else -> false
    }

    suspend fun list(h: ManagedHost): Result<List<ManagedClient>> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT, DeployKinds.MRTT -> qwdttList(h)
                DeployKinds.WDTT_PLUS -> wdttList(h)
                DeployKinds.FREETURN -> freeturnList(h)
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.list(h)
                DeployKinds.CSQTT -> throw IllegalStateException(UiText.get(R.string.ui_u_csqtt_upravlenie_cherez_veb_panel))
                else -> throw IllegalStateException(UiText.get(R.string.ui_upravlenie_klientami_nedostupno))
            }
        }
    }

    suspend fun create(
        h: ManagedHost,
        label: String,
        hashes: String,
        days: Int,
        maxDevices: Int,
        password: String,
        docUrl: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT, DeployKinds.MRTT -> {
                    val q = linkedMapOf(
                        "days" to (if (days > 0) days else 30).coerceIn(1, 365).toString(),
                        "max_devices" to (if (maxDevices > 0) maxDevices else 1).coerceIn(1, 100).toString(),
                    )
                    if (label.isNotBlank()) q["label"] = label
                    if (h.kind != DeployKinds.MRTT && hashes.isNotBlank()) q["vk_hash"] = hashes
                    qwdttCall(h, "/admin/passwords", q)
                    ""
                }
                DeployKinds.WDTT_PLUS -> {
                    val args = mutableListOf("create", "--days", days.coerceIn(0, 365).toString())
                    if (label.isNotBlank()) args += listOf("--label", label.trim())
                    if (hashes.isNotBlank()) args += listOf("--vk-hash", hashes)
                    if (password.isNotBlank()) args += listOf("--client-password", password)
                    wdttCall(h, args)
                    ""
                }
                DeployKinds.FREETURN -> freeturnCall(h, listOf("client-add", "--name=$label")).getString("link")
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.create(h, label, docUrl)
                DeployKinds.CSQTT -> throw IllegalStateException(UiText.get(R.string.ui_klyuchi_vydayutsya_v_veb_paneli_csqtt))
                else -> throw IllegalStateException(UiText.get(R.string.ui_ne_podderzhivaetsya))
            }
        }
    }

    suspend fun update(
        h: ManagedHost,
        c: ManagedClient,
        label: String,
        hashes: String,
        days: Int,
        maxDevices: Int,
        newPassword: String,
        disabled: Boolean? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT, DeployKinds.MRTT -> {
                    val q = linkedMapOf("password" to c.password)
                    if (label != c.label) q["label"] = label
                    if (h.kind != DeployKinds.MRTT && hashes != c.hashes) q["vk_hash"] = hashes
                    if (days > 0) q["days"] = days.coerceIn(1, 365).toString()
                    if (maxDevices > 0 && maxDevices != c.maxDevices) q["max_devices"] = maxDevices.coerceIn(1, 100).toString()
                    qwdttCall(h, "/admin/passwords/update", q)
                    if (disabled != null && disabled != c.disabled) {
                        qwdttCall(h, if (disabled) "/admin/passwords/deactivate" else "/admin/passwords/activate", mapOf("password" to c.password))
                    }
                }
                DeployKinds.WDTT_PLUS -> {
                    if (label != c.label) wdttCall(h, listOf("set-label", "--password", c.password, "--label", label))
                    if (days > 0) wdttCall(h, listOf("set-expiry", "--password", c.password, "--days", days.coerceIn(0, 365).toString()))
                    if (hashes != c.hashes) wdttCall(h, listOf("set-hash", "--password", c.password, "--vk-hash", hashes))
                    if (newPassword.isNotBlank()) wdttCall(h, listOf("set-password", "--password", c.password, "--new-password", newPassword))
                    if (disabled != null && disabled != c.disabled) {
                        wdttCall(h, listOf(if (disabled) "deactivate" else "activate", "--password", c.password))
                    }
                }
                DeployKinds.FREETURN -> throw IllegalStateException(UiText.get(R.string.ui_klient_freeturn_peresozdaetsya_zanovo))
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.setEnabled(h, c.id, disabled ?: !c.disabled)
                else -> throw IllegalStateException(UiText.get(R.string.ui_ne_podderzhivaetsya))
            }
        }
    }

    suspend fun delete(h: ManagedHost, c: ManagedClient): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT, DeployKinds.MRTT -> qwdttCall(h, "/admin/passwords/delete", mapOf("password" to c.password))
                DeployKinds.WDTT_PLUS -> wdttCall(h, listOf("delete", "--password", c.password))
                DeployKinds.FREETURN -> freeturnCall(h, listOf("client-remove", "--name=${c.id}"))
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.delete(h, c.id)
                else -> throw IllegalStateException(UiText.get(R.string.ui_ne_podderzhivaetsya))
            }
            Unit
        }
    }

    suspend fun unbind(h: ManagedHost, c: ManagedClient, deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT -> qwdttCall(h, "/admin/passwords/unbind-device", mapOf("password" to c.password, "device_id" to deviceId))
                DeployKinds.WDTT_PLUS -> wdttCall(h, listOf("unbind", "--password", c.password))
                DeployKinds.MRTT -> qwdttCall(h, "/admin/passwords/unbind-device", mapOf("password" to c.password, "device_id" to deviceId))
                else -> throw IllegalStateException(UiText.get(R.string.ui_ne_podderzhivaetsya))
            }
            Unit
        }
    }

    suspend fun link(h: ManagedHost, c: ManagedClient): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT -> {
                    val q = JSONObject().put("name", c.title).put("peer", DeployKinds.peer(h.host, h.dtlsPort))
                        .put("hashes", c.hashes).put("workers", 18).put("port", 9000)
                        .put("raw", c.rawPort.takeIf { it > 0 } ?: h.rawPort)
                        .put("direct", c.directPort.takeIf { it > 0 } ?: DeployKinds.port(h, "directPort"))
                        .put("pass", c.password)
                    if (c.diagKey.isNotBlank()) q.put("dk", c.diagKey)
                    val fields = listOf("name", "peer", "hashes", "workers", "port", "raw", "direct", "pass", "dk")
                    "qwdtt://config?" + fields.filter { q.has(it) }.joinToString("&") { "${DeployKinds.encode(it)}=${DeployKinds.encode(q.optString(it))}" }
                }
                DeployKinds.MRTT -> DeployProtocol.mrttLink(h, c.password, c.title)
                DeployKinds.WDTT_PLUS -> DeployKinds.wdttLink(h, c.title, c.password, c.hashes)
                DeployKinds.FREETURN -> freeturnCall(h, listOf("client-conf", "--name=${c.id}")).getString("link")
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.rotateOrLink(h, c)
                else -> throw IllegalStateException(UiText.get(R.string.ui_dlya_etogo_servera_ssylki_vydayutsya_v_paneli))
            }
        }
    }

    private fun pinnedClient(pin: String): OkHttpClient {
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

    private fun qwdttHttp(h: ManagedHost, base: String, path: String, form: Map<String, String>?, json: JSONObject?) {
        val client = pinnedClient(h.adminPin)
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

    private fun qwdttGet(h: ManagedHost, base: String, path: String): JSONObject {
        val client = pinnedClient(h.adminPin)
        val req = Request.Builder().url(base + path).header("Authorization", "Bearer " + h.adminToken).get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(text.take(200).ifBlank { "HTTP ${resp.code}" })
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    private fun qwdttCall(h: ManagedHost, path: String, form: Map<String, String>?) {
        if (h.kind == DeployKinds.MRTT) {
            val ssh = DeploySsh.connect(h)
            try {
                val local = ssh.setPortForwardingL("127.0.0.1", 0, "127.0.0.1", h.adminPort)
                qwdttHttp(h, "https://127.0.0.1:$local", path, form, null)
            } finally {
                runCatching { ssh.disconnect() }
            }
        } else {
            val host = if (h.host.contains(':') && !h.host.startsWith("[")) "[${h.host}]" else h.host
            if (form == null) {
                qwdttGet(h, "https://$host:${h.adminPort}", path)
                Unit
            } else {
                qwdttHttp(h, "https://$host:$h.adminPort", path, form, null)
            }
        }
    }

    private fun parseQwdtt(o: JSONObject) = ManagedClient(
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

    private fun qwdttList(h: ManagedHost): List<ManagedClient> {
        val get = { base: String ->
            val obj = qwdttGet(h, base, "/admin/passwords")
            val arr = obj.optJSONArray("passwords") ?: JSONArray()
            (0 until arr.length()).map { parseQwdtt(arr.getJSONObject(it)) }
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

    private suspend fun wdttCall(h: ManagedHost, args: List<String>): JSONObject {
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

    private suspend fun wdttList(h: ManagedHost): List<ManagedClient> {
        val json = wdttCall(h, listOf("list"))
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

    private suspend fun freeturnCall(h: ManagedHost, args: List<String>): JSONObject {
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

    private suspend fun freeturnList(h: ManagedHost): List<ManagedClient> {
        val arr = freeturnCall(h, listOf("client-list")).optJSONArray("clients") ?: JSONArray()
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
}
