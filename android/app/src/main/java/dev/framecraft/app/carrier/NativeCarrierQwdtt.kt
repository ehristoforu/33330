package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun qwdttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
    val cfg = NativeSchema.initialConfig(profile)
    val teams = NativeSchema.isTeams(cfg)
    val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
    val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
    val password = cfg.optString("password").ifBlank { profile.server.password }
    require(host.isNotBlank()) { UiText.get(R.string.ui_qwdtt_ne_zadan_server) }
    require(port in 1..65535) { UiText.get(R.string.ui_qwdtt_nevernyy_port_servera) }
    require(password.isNotBlank()) { UiText.get(R.string.ui_qwdtt_ne_zadan_parol) }
    require(!password.contains('|') && !password.contains('\n') && !password.contains('\r')) { UiText.get(R.string.ui_qwdtt_nedopustimyy_simvol_v_parole) }
    val rawMode = cfg.optString("mode", "wg").ifBlank { "wg" }.lowercase() in setOf("raw", "rawtun")
    val rawPort = cfg.optInt("raw_port", profile.server.rawPort).takeIf { it in 1..65535 } ?: profile.server.rawPort
    val directPort = cfg.optInt("direct_port", 56002).takeIf { it in 1..65535 } ?: 56002
    val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
    val hashSource = cfg.optString("hash_source", "manual").ifBlank { "manual" }
    val accountMode = !teams
    if (accountMode) {
        require(token.isNotBlank()) { UiText.get(R.string.ui_qwdtt_voydite_v_akkaunt_vk) }
        require(token.length <= 4096 && token.none(Char::isWhitespace)) { UiText.get(R.string.ui_qwdtt_nevernyy_vk_token) }
    }
    val maxWorkers = if (accountMode) 162 else 27
    val workers = normalizeWorkers(cfg.optInt("workers", profile.workers), maxWorkers)
    val obfs = cfg.optString("obfs", "audio").ifBlank { "audio" }
    require(obfs in setOf("audio", "video")) { UiText.get(R.string.ui_qwdtt_nevernaya_obfuskatsiya) }
    val goDns = cfg.optString("go_dns", "yandex").ifBlank { "yandex" }
    val vkAnonPath = cfg.optString("vk_anon_path", "vkcalls").ifBlank { "vkcalls" }
    val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
    require(vkAnonPath in setOf("vkcalls", "legacy")) { UiText.get(R.string.ui_qwdtt_nevernyy_rezhim_avtorizatsii_vk) }
    require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_qwdtt_nevernyy_rezhim_kapchi) }
    val turnTransport = when {
        cfg.has("turn_transport") -> cfg.optString("turn_transport").lowercase().let { if (it == "udp") "udp" else "tcp" }
        cfg.has("turn_tcp") -> if (cfg.optBoolean("turn_tcp", true)) "tcp" else "udp"
        else -> "tcp"
    }
    val device = cfg.optString("device_id").ifBlank { deviceId }
    require(device.isNotBlank() && device.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_qwdtt_nevernyy_identifikator_ustroystva) }
    val o = JSONObject()
        .put("type", "qwdtt")
        .put("tag", profile.name)
        .put("server", host)
        .put("server_port", port)
        .put("peer", hostPort(host, if (rawMode) rawPort else port))
        .put("password", password)
        .put("hashes", JSONArray())
        .put("hash_source", if (accountMode) "manual" else hashSource)
        .put("mode", if (rawMode) "raw" else "wg")
        .put("raw_port", rawPort)
        .put("direct_port", directPort)
        .put("workers", workers)
        .put("turn_tcp", turnTransport == "tcp")
        .put("turn_transport", turnTransport)
        .put("obfs", obfs)
        .put("go_dns", goDns)
        .put("vk_anon_path", vkAnonPath)
        .put("captcha_mode", captcha)
        .put("device_id", device)
        .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
        .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
        .put("listen", "127.0.0.1:$udpPort")
        .put("diag_ports", "dtls=$port,raw=$rawPort,direct=$directPort")
        .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
    if (teams) {
        o.put("vk_auth", "teams")
        o.remove("turn_account")
    } else {
        o.put("turn_account", JSONObject().put("provider", "vk").put("token", token).put("device_id", device))
        o.remove("vk_auth")
    }
    return o
}

internal fun csqttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
    val cfg = NativeSchema.initialConfig(profile)
    val teams = NativeSchema.isTeams(cfg)
    val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
    val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
    val password = cfg.optString("password").ifBlank { profile.server.password }
    require(host.isNotBlank()) { UiText.get(R.string.ui_csqtt_ne_zadan_server) }
    require(port in 1..65535) { UiText.get(R.string.ui_csqtt_nevernyy_port_servera) }
    require(password.isNotBlank()) { UiText.get(R.string.ui_csqtt_ne_zadan_parol) }
    require(password.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_csqtt_nedopustimyy_simvol_v_parole) }
    val hashes = NativeSchema.hashesFrom(cfg).take(6)
    val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
    require(token.length <= 4096 && token.none(Char::isWhitespace)) { UiText.get(R.string.ui_csqtt_nevernyy_vk_token) }
    val autoJs = !teams && token.isNotBlank()
    if (!teams) {
        require(autoJs || hashes.isNotEmpty()) { UiText.get(R.string.ui_csqtt_dobavte_heshi_vk_voydite_v_akkaunt_ili_vyb) }
        if (!autoJs) {
            require(hashes.all { it.length >= 16 && it.none { ch -> ch == ',' || ch.isWhitespace() } }) { UiText.get(R.string.ui_csqtt_nekorrektnyy_hesh_zvonka) }
        }
    }
    val version = cfg.optString("csqtt_version", "2.5.0").ifBlank { "2.5.0" }
    require(version in setOf("2.5.0", "2.5.3", "2.1.9")) { UiText.get(R.string.ui_csqtt_neizvestnaya_versiya, version) }
    val variant = when (version) {
        "2.1.9" -> "compat"
        "2.5.3" -> "csqttr"
        else -> "legacy"
    }
    val workers = normalizeCsqttWorkers(cfg.optInt("workers", profile.workers))
    val turnTransport = when (cfg.optString("turn_transport").ifBlank { if (cfg.optBoolean("turn_tcp", false)) "tcp_tls" else "udp" }) {
        "tcp", "tcp-tls", "tcp/tls", "tcp_tls" -> "tcp_tls"
        else -> "udp"
    }
    val srtp = cfg.optString("srtp_mode").ifBlank { cfg.optString("native_srtp", "auto").ifBlank { "auto" } }.lowercase().let {
        when (it) {
            "wrap-srtp", "wrap_srtp", "legacy", "wrap" -> "wrap"
            "dtls-srtp", "dtls_srtp", "dtls" -> "dtls"
            else -> "auto"
        }
    }
    val obfs = cfg.optString("obfs", "unified").ifBlank { "unified" }
    require(obfs in setOf("audio", "video", "unified")) { UiText.get(R.string.ui_csqtt_nevernaya_obfuskatsiya) }
    val fingerprint = cfg.optString("fingerprint", "firefox").ifBlank { "firefox" }
    val clientIds = cfg.optString("client_ids", "8202606,6287487").ifBlank { "8202606,6287487" }
    val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
    require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_csqtt_nevernyy_rezhim_kapchi) }
    val vkAnonPath = if (teams) "vkcalls" else if (autoJs) "auto_js" else cfg.optString("vk_anon_path", "vkcalls").ifBlank { "vkcalls" }
    require(vkAnonPath in setOf("vkcalls", "legacy", "auto_js")) { UiText.get(R.string.ui_csqtt_nevernyy_rezhim_avtorizatsii_vk) }
    val device = cfg.optString("device_id").ifBlank { deviceId }
    require(device.isNotBlank() && device.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_csqtt_nevernyy_identifikator_ustroystva) }
    val generation = cfg.optLong("generation", 0L).takeIf { it > 0L }
        ?: maxOf(csqttGeneration.incrementAndGet(), System.currentTimeMillis() / 1000L)
    val salt = cfg.optString("salt").ifBlank { UUID.randomUUID().toString().replace("-", "") }
    val o = JSONObject()
        .put("type", "csqtt")
        .put("tag", profile.name)
        .put("server", host)
        .put("server_port", port)
        .put("peer", hostPort(host, port))
        .put("password", password)
        .put("hashes", JSONArray(if (teams) listOf("framecraftvkteamsguest") else if (autoJs) emptyList<String>() else hashes))
        .put("hash_source", if (teams) "manual" else if (autoJs) "auto_js" else "manual")
        .put("vk_anon_path", vkAnonPath)
        .put("turn_transport", turnTransport)
        .put("turn_tcp", turnTransport.startsWith("tcp"))
        .put("srtp_mode", srtp)
        .put("native_srtp", srtp)
        .put("fingerprint", fingerprint)
        .put("client_ids", clientIds)
        .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
        .put("csqtt_version", version)
        .put("obfs", obfs)
        .put("workers", workers)
        .put("device_id", device)
        .put("captcha_mode", captcha)
        .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
        .put("generation", generation)
        .put("salt", salt)
        .put("protocol_variant", variant)
        .put("backend", "csqtt")
        .put("listen", "127.0.0.1:$udpPort")
        .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
    if (teams) {
        o.put("turn_account", JSONObject().put("provider", "teams"))
        o.remove("vk_access_token")
        o.remove("prefer_teams")
    } else {
        if (autoJs && token.isNotBlank()) o.put("vk_access_token", token) else o.remove("vk_access_token")
        o.remove("prefer_teams")
    }
    return o
}
