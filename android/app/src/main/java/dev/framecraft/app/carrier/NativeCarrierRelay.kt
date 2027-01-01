package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun mrttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
    val cfg = NativeSchema.initialConfig(profile)
    val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
    val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
    val password = cfg.optString("password").ifBlank { profile.server.password }
    require(host.isNotBlank()) { UiText.get(R.string.ui_mrtt_ne_zadan_server) }
    require(port in 1..65535) { UiText.get(R.string.ui_mrtt_nevernyy_port_servera) }
    require(password.isNotBlank()) { UiText.get(R.string.ui_mrtt_ne_zadan_parol) }
    require(password.none { it == '|' || it.isISOControl() }) { UiText.get(R.string.ui_mrtt_nedopustimyy_simvol_v_parole) }
    val provider = when (cfg.optString("provider", profile.provider).lowercase()) {
        "max" -> "max"
        "teams", "vk-teams" -> "teams"
        else -> "vk"
    }
    val vkToken = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
    val maxToken = profile.maxToken.ifBlank { cfg.optString("max_token") }.trim()
    val token = if (provider == "max") maxToken else if (provider == "vk") vkToken else ""
    val device = cfg.optString("device_id").ifBlank { deviceId }
    val workers = cfg.optInt("workers", profile.workers).coerceIn(1, 100)
    val turnTransport = cfg.optString("turn_transport", "udp").ifBlank { "udp" }.let { if (it == "udp") "udp" else "tcp" }
    val srtp = cfg.optString("srtp_mode").ifBlank { cfg.optString("native_srtp", "auto").ifBlank { "auto" } }
    require(srtp in setOf("auto", "wrap", "dtls")) { UiText.get(R.string.ui_mrtt_nevernyy_rezhim_srtp) }
    val clientPort = cfg.optInt("client_port", 9000).takeIf { it in 1..65535 } ?: 9000
    val useServer = cfg.optBoolean("use_server", true)
    val o = JSONObject()
        .put("type", "mrtt")
        .put("tag", profile.name)
        .put("server", host)
        .put("server_port", port)
        .put("peer", hostPort(host, port))
        .put("password", password)
        .put("provider", provider)
        .put("server_access", jsonText(cfg, "server_access"))
        .put("binding", jsonText(cfg, "binding"))
        .put("use_server", useServer)
        .put("workers", workers)
        .put("client_port", clientPort)
        .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
        .put("turn_transport", turnTransport)
        .put("native_srtp", srtp)
        .put("srtp_mode", srtp)
        .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
        .put("device_id", device)
        .put("listen", "127.0.0.1:$udpPort")
        .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
    if (provider == "teams") {
        o.put("teams", true)
        o.remove("turn_account")
        o.remove("vk_token")
        o.remove("max_token")
    } else {
        if (token.isNotBlank()) {
            o.put("turn_account", JSONObject().put("provider", provider).put("token", token).put("device_id", device))
            if (provider == "max") o.put("max_token", token) else o.put("vk_token", token)
        }
        o.remove("teams")
    }
    return o
}

internal fun freeturnConfig(profile: Profile, udpPort: Int, credentials: CarrierBridgeCredentials, stateDir: String): JSONObject {
    val cfg = NativeSchema.initialConfig(profile)
    val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
    val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
    require(host.isNotBlank()) { UiText.get(R.string.ui_freeturn_ne_zadan_server) }
    require(port in 1..65535) { UiText.get(R.string.ui_freeturn_nevernyy_port_servera) }
    val provider = cfg.optString("provider", "vk").ifBlank { "vk" }.let { if (it == "direct") "direct" else "vk" }
    val teams = provider != "direct" && NativeSchema.isTeams(cfg)
    val rawLinks = listText(cfg, "links").ifBlank { profile.invite }
    val links = rawLinks.split('\n', ',').map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { it.substringAfterLast("join/").substringBefore('?').substringBefore('#').trimEnd('/') }
        .filter { it.isNotEmpty() && it.none(Char::isWhitespace) }
        .distinct()
        .map { "https://vk.com/call/join/$it" }
    val effectiveLinks = when {
        links.isNotEmpty() -> links
        teams -> listOf("https://vk.com/call/join/vkteams")
        else -> emptyList()
    }
    require(provider == "direct" || effectiveLinks.isNotEmpty()) { UiText.get(R.string.ui_freeturn_dobavte_ssylku_na_zvonok_vk_ili_vyberit) }
    val threads = cfg.optInt("threads", 12).coerceIn(0, 256).let { if (it == 0) 12 else it }
    val streams = cfg.optInt("streams_per_cred", 12).coerceIn(0, 256).let { if (it == 0) 12 else it }
    val relayTransport = cfg.optString("relay_transport", "tcp").ifBlank { "tcp" }.let { if (it == "udp") "udp" else "tcp" }
    val tunnelMode = cfg.optString("tunnel_mode", "udp").ifBlank { "udp" }.let { if (it == "tcp") "tcp" else "udp" }
    val tcp = tunnelMode == "tcp"
    val wg = cfg.optString("wg_config").trim()
    require(wg.isEmpty() || wg.contains("[Interface]", ignoreCase = true)) { UiText.get(R.string.ui_freeturn_proverte_konfiguratsiyu_wireguard_ili_a) }
    val tunnel = !tcp && wg.isNotEmpty()
    val obfProfile = cfg.optString("obf_profile", "none").ifBlank { "none" }
    require(obfProfile in setOf("none", "rtpopus", "rtpopus2", "rtpopus3")) { UiText.get(R.string.ui_freeturn_nevernaya_obfuskatsiya) }
    val obfKey = cfg.optString("obf_key").trim()
    if (obfProfile != "none") require(obfKey.matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_freeturn_klyuch_obfuskatsii_dolzhen_byt_64_hex_s) }
    val obfTiming = cfg.optInt("obf_timing", 0).coerceAtLeast(0)
    val clientId = cfg.optString("client_id").trim()
    val dnsMode = cfg.optString("dns_mode", "auto").ifBlank { "auto" }
    require(dnsMode in setOf("auto", "plain", "doh")) { UiText.get(R.string.ui_freeturn_nevernyy_rezhim_dns) }
    val dnsServers = cfg.optString("dns_servers").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
    val bond = tcp && cfg.optBoolean("bond", false)
    val kcp = cfgValue(cfg, "kcp") as? JSONObject
    val proxy = JSONObject().put("mode", tunnelMode).put("listen", "127.0.0.1:$udpPort").also {
        if (bond) it.put("bond", true)
    }
    val core = JSONObject()
        .put("peer", hostPort(host, port))
        .put("clientId", clientId)
        .put("subUrl", "")
        .put("provider", provider)
        .put("routes", false)
        .put("turn", JSONObject()
            .put("n", if (provider == "direct") 1 else threads)
            .put("transport", relayTransport)
            .put("host", cfg.optString("turn_host").trim())
            .put("port", ""))
        .put("proxy", proxy)
        .put("vk", JSONObject()
            .put("links", JSONArray(effectiveLinks))
            .put("streamsPerCred", streams)
            .put("platform", "mobile"))
        .put("obf", JSONObject()
            .put("profile", obfProfile)
            .put("key", if (obfProfile == "none") "" else obfKey)
            .put("timingMs", if (obfProfile == "none") 0 else obfTiming))
        .put("dns", JSONObject()
            .put("mode", dnsMode)
            .put("servers", JSONArray(dnsServers)))
        .put("log", JSONObject().put("debug", false))
        .put("tunnel", JSONObject()
            .put("mode", if (tunnel) "awg" else "none")
            .put("config", if (tunnel) wg else "")
            .put("mtu", 1280))
    if (tcp && kcp != null) core.put("kcp", kcp)
    val o = JSONObject()
        .put("core", core)
        .put("state_dir", stateDir)
        .put("vk_token", if (provider == "direct" || teams) "" else token)
        .put("socks", "127.0.0.1:$udpPort")
        .put("socks_user", credentials.username)
        .put("socks_pass", credentials.password)
    if (teams && provider != "direct") o.put("teams", true)
    return o
}

private fun jsonText(cfg: JSONObject, key: String): String {
    val raw = cfg.opt(key) ?: return ""
    return when (raw) {
        is JSONObject, is JSONArray -> raw.toString()
        JSONObject.NULL -> ""
        else -> raw.toString()
    }
}

private fun cfgValue(cfg: JSONObject, key: String): Any? = cfg.opt(key)

private fun listText(cfg: JSONObject, key: String): String {
    val raw = cfg.opt(key) ?: return ""
    return when (raw) {
        is JSONArray -> (0 until raw.length()).joinToString("\n") { raw.optString(it) }
        JSONObject.NULL -> ""
        else -> raw.toString()
    }
}
