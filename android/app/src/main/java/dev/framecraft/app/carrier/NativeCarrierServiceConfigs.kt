package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun s3BypassConfig(profile: Profile): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    o.put("type", "s3bypass")
    val storage = o.optJSONObject("storage") ?: error(UiText.get(R.string.ui_s3_profil_net_storage))
    require(storage.optString("bucket").isNotBlank() && storage.optString("accessKey").isNotBlank() && storage.optString("secretKey").isNotBlank()) {
        UiText.get(R.string.ui_s3_profil_zapolnite_bucket_accesskey_secretkey)
    }
    require(storage.optString("endpoint").isNotBlank() || storage.optString("region").isNotBlank()) {
        UiText.get(R.string.ui_s3_profil_ukazhite_endpoint_ili_region)
    }
    return o
}

internal fun aivpnConfig(profile: Profile): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    val key = o.optString("key").trim()
    require(key.startsWith("aivpn://", true)) { UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch) }
    val payload = runCatching {
        val raw = key.substring(8).trimEnd('=')
        JSONObject(String(java.util.Base64.getUrlDecoder().decode(raw), Charsets.UTF_8))
    }.getOrNull() ?: error(UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch))
    require(payload.optString("s").isNotBlank() && payload.optString("k").isNotBlank()) { UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch) }
    val mask = o.optString("mask", "auto").ifBlank { "auto" }
    require(mask in setOf(
        "auto", "webrtc_zoom_v3", "quic_https_v2", "webrtc_yandex_telemost_v1",
        "webrtc_vk_teams_v1", "webrtc_sberjazz_v1", "telegram_calls_v1", "whatsapp_voip_v1",
        "vk_video_v1", "sber_salute_v1", "avito_api_v1",
    )) { UiText.get(R.string.ui_ai_profil_neizvestnyy_profil_trafika) }
    val adaptive = o.optInt("adaptive_level", 0)
    require(adaptive in 0..3) { UiText.get(R.string.ui_ai_profil_nevernyy_uroven_adaptatsii) }
    val admin = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
    val dnsValue = o.opt("dns")
    val dnsList = when (dnsValue) {
        is JSONArray -> (0 until dnsValue.length()).mapNotNull { dnsValue.optString(it).takeIf { v -> v.isNotBlank() } }
        is String -> dnsValue.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }
    require(dnsList.size <= 4 && dnsList.all { it.matches(Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")) }) {
        UiText.get(R.string.ui_ai_profil_dns_do_chetyreh_ipv4_adresov)
    }
    o.put("type", "aivpn")
    o.put("key", key)
    o.put("mask", mask)
    o.put("polymorphic", o.optBoolean("polymorphic", false))
    o.put("adaptive_level", adaptive)
    if (dnsList.isNotEmpty()) o.put("dns", JSONArray(dnsList)) else o.remove("dns")
    o.put("admin", "127.0.0.1:$admin")
    return o
}

internal fun sstpConfig(profile: Profile): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    o.put("type", "sstp")
    val server = o.optString("server").trim()
    val port = o.optInt("server_port", 443)
    require(server.isNotBlank() && port in 1..65535) { UiText.get(R.string.ui_sstp_nevernyy_server) }
    require(o.optString("username").isNotBlank() && o.optString("password").isNotBlank()) { UiText.get(R.string.ui_sstp_nuzhny_login_i_parol) }
    o.put("server", server)
    o.put("server_port", port)
    if (!o.has("allow_insecure")) o.put("allow_insecure", false)
    if (!o.has("use_server_dns")) o.put("use_server_dns", false)
    return o
}
