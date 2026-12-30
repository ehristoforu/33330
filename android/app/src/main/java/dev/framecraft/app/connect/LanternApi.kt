package dev.framecraft.app.connect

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
        if (!LanternControl.available()) return "Lantern не запущен"
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/select", JSONObject().put("tag", tag), timeoutMs = 4_000)
        }.getOrNull() ?: return "Lantern не запущен"
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { "не удалось выбрать сервер" }
    }

    fun refreshServerPings(): String? {
        if (!LanternControl.available()) return "Lantern не запущен"
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/ping", JSONObject(), timeoutMs = 95_000)
        }.getOrNull() ?: return "проверка серверов не удалась"
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { "проверка серверов не удалась" }
    }

    fun switchServerPool(pool: String): String? {
        if (!LanternControl.available()) return null
        LanternIdleReaper.touch()
        val response = runCatching {
            LanternControl.request("POST", "/pool", JSONObject().put("pool", pool), timeoutMs = 4_000)
        }.getOrNull() ?: return null
        return if (response.optBoolean("ok")) null
        else response.optString("error").ifBlank { "не удалось сменить пул" }
    }
}
