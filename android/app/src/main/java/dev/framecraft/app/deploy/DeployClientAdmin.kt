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
                DeployKinds.QWDTT, DeployKinds.MRTT -> adminQwdttList(h)
                DeployKinds.WDTT_PLUS -> adminWdttList(h)
                DeployKinds.FREETURN -> adminFreeturnList(h)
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
                    adminQwdttCall(h, "/admin/passwords", q)
                    ""
                }
                DeployKinds.WDTT_PLUS -> {
                    val args = mutableListOf("create", "--days", days.coerceIn(0, 365).toString())
                    if (label.isNotBlank()) args += listOf("--label", label.trim())
                    if (hashes.isNotBlank()) args += listOf("--vk-hash", hashes)
                    if (password.isNotBlank()) args += listOf("--client-password", password)
                    adminWdttCall(h, args)
                    ""
                }
                DeployKinds.FREETURN -> adminFreeturnCall(h, listOf("client-add", "--name=$label")).getString("link")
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
                    adminQwdttCall(h, "/admin/passwords/update", q)
                    if (disabled != null && disabled != c.disabled) {
                        adminQwdttCall(h, if (disabled) "/admin/passwords/deactivate" else "/admin/passwords/activate", mapOf("password" to c.password))
                    }
                }
                DeployKinds.WDTT_PLUS -> {
                    if (label != c.label) adminWdttCall(h, listOf("set-label", "--password", c.password, "--label", label))
                    if (days > 0) adminWdttCall(h, listOf("set-expiry", "--password", c.password, "--days", days.coerceIn(0, 365).toString()))
                    if (hashes != c.hashes) adminWdttCall(h, listOf("set-hash", "--password", c.password, "--vk-hash", hashes))
                    if (newPassword.isNotBlank()) adminWdttCall(h, listOf("set-password", "--password", c.password, "--new-password", newPassword))
                    if (disabled != null && disabled != c.disabled) {
                        adminWdttCall(h, listOf(if (disabled) "deactivate" else "activate", "--password", c.password))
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
                DeployKinds.QWDTT, DeployKinds.MRTT -> adminQwdttCall(h, "/admin/passwords/delete", mapOf("password" to c.password))
                DeployKinds.WDTT_PLUS -> adminWdttCall(h, listOf("delete", "--password", c.password))
                DeployKinds.FREETURN -> adminFreeturnCall(h, listOf("client-remove", "--name=${c.id}"))
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.delete(h, c.id)
                else -> throw IllegalStateException(UiText.get(R.string.ui_ne_podderzhivaetsya))
            }
            Unit
        }
    }

    suspend fun unbind(h: ManagedHost, c: ManagedClient, deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (h.kind) {
                DeployKinds.QWDTT -> adminQwdttCall(h, "/admin/passwords/unbind-device", mapOf("password" to c.password, "device_id" to deviceId))
                DeployKinds.WDTT_PLUS -> adminWdttCall(h, listOf("unbind", "--password", c.password))
                DeployKinds.MRTT -> adminQwdttCall(h, "/admin/passwords/unbind-device", mapOf("password" to c.password, "device_id" to deviceId))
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
                DeployKinds.FREETURN -> adminFreeturnCall(h, listOf("client-conf", "--name=${c.id}")).getString("link")
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFluxAdmin.rotateOrLink(h, c)
                else -> throw IllegalStateException(UiText.get(R.string.ui_dlya_etogo_servera_ssylki_vydayutsya_v_paneli))
            }
        }
    }
}
