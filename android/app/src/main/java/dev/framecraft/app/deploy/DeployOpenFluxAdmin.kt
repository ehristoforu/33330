package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.ManagedHost
import org.json.JSONArray
import org.json.JSONObject

object DeployOpenFluxAdmin {
    private suspend fun curl(h: ManagedHost, method: String, path: String, body: String? = null): String {
        val ssh = DeploySsh.connect(h)
        try {
            val data = if (body != null) " -H 'Content-Type: application/json' -d ${DeployKinds.quote(body)}" else ""
            val cmd = "curl -fsS --max-time 25 -X $method -H ${DeployKinds.quote("Authorization: Bearer " + h.adminToken)}$data http://127.0.0.1:8080$path"
            val res = DeploySsh.exec(ssh, cmd, 40_000, root = false)
            if (res.first != 0) throw IllegalStateException(res.second.trim().takeLast(400).ifBlank { UiText.get(R.string.ui_http_api_openflux_nedostupen) })
            return res.second.trim()
        } finally {
            runCatching { ssh.disconnect() }
        }
    }

    suspend fun list(h: ManagedHost): List<ManagedClient> {
        val text = curl(h, "GET", "/v1/admin/keys")
        val arr = runCatching { JSONArray(text) }.getOrElse { throw IllegalStateException(text.take(300)) }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ManagedClient(
                id = o.optString("ID").ifBlank { o.optString("id") },
                label = o.optString("Label").ifBlank { o.optString("label") },
                disabled = !o.optBoolean("Enabled", o.optBoolean("enabled", true)),
                detail = o.optString("DocURL").ifBlank { o.optString("doc_url") },
                upBytes = o.optLong("BytesSentTotal").let { if (it > 0) it else o.optLong("bytes_sent_total") },
                downBytes = o.optLong("BytesReceivedTotal").let { if (it > 0) it else o.optLong("bytes_received_total") },
            )
        }
    }

    suspend fun create(h: ManagedHost, label: String, docUrl: String): String {
        if (docUrl.isBlank()) throw IllegalStateException(UiText.get(R.string.ui_ukazhite_ssylku_na_dokument))
        val body = JSONObject().put("label", label).put("doc_url", docUrl).put("transport", "yandex").toString()
        val text = curl(h, "POST", "/v1/admin/keys", body)
        val json = JSONObject(text)
        val deep = json.optString("deep_link")
        return if (deep.startsWith("openflux://")) deep
        else DeployProtocol.openFluxKeyLink(label, json.optString("token"), docUrl, DeployKinds.extraString(h, "panelUrl"))
    }

    suspend fun delete(h: ManagedHost, id: String) {
        curl(h, "DELETE", "/v1/admin/keys/$id")
    }

    suspend fun setEnabled(h: ManagedHost, id: String, enabled: Boolean) {
        curl(h, "POST", "/v1/admin/keys/$id/" + if (enabled) "enable" else "disable")
    }

    suspend fun rotateOrLink(h: ManagedHost, c: ManagedClient): String {
        val text = curl(h, "POST", "/v1/admin/keys/${c.id}/rotate-token")
        val json = JSONObject(text)
        val deep = json.optString("deep_link")
        return if (deep.startsWith("openflux://")) deep
        else DeployProtocol.openFluxKeyLink(c.label, json.optString("token"), c.detail, DeployKinds.extraString(h, "panelUrl"))
    }
}
