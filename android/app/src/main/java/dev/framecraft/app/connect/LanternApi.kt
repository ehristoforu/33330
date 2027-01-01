package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject

object LanternApi {
    fun trafficCountersOrNull(): Pair<Long, Long>? = runCatching {
        val response = LanternControl.request("GET", "/traffic", timeoutMs = 1500)
        response.optLong("tx", 0L) to response.optLong("rx", 0L)
    }.getOrNull()

    fun serversSnapshot(timeoutMs: Int = 2_000): JSONObject? {
        if (!LanternControl.available()) return null
        LanternIdleReaper.touch()
        return runCatching {
            LanternControl.request("GET", "/servers", timeoutMs = timeoutMs).optJSONObject("data")
        }.getOrNull()
    }

    fun selectServer(tag: String): String? {
        if (!LanternControl.available()) return UiText.get(R.string.ui_lantern_ne_zapuschen)
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/select", JSONObject().put("tag", tag), timeoutMs = 4_000)
        }.getOrNull() ?: return UiText.get(R.string.ui_lantern_ne_zapuschen)
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { UiText.get(R.string.ui_ne_udalos_vybrat_server) }
    }

    fun refreshServerPings(): String? {
        if (!LanternControl.available()) return UiText.get(R.string.ui_lantern_ne_zapuschen)
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/ping", JSONObject(), timeoutMs = 95_000)
        }.getOrNull() ?: return UiText.get(R.string.ui_proverka_serverov_ne_udalas)
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { UiText.get(R.string.ui_proverka_serverov_ne_udalas) }
    }

    fun switchServerPool(pool: String): String? {
        if (!LanternControl.available()) return null
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/pool", JSONObject().put("pool", pool), timeoutMs = 4_000)
        }.getOrNull() ?: return null
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { UiText.get(R.string.ui_ne_udalos_smenit_pul) }
    }
}
