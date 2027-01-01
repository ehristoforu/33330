package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun wdttPlusConfig(
    profile: Profile,
    socksPort: Int,
    udpPort: Int,
    deviceId: String,
    credentials: CarrierBridgeCredentials,
    privateDir: String,
): JSONObject {
    val cfg = NativeSchema.initialConfig(profile)
    val teams = NativeSchema.isTeams(cfg)
    val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
    val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
    val password = cfg.optString("password").ifBlank { profile.server.password }
    require(host.isNotBlank()) { UiText.get(R.string.ui_wdtt_plus_ne_zadan_server) }
    require(port in 1..65535) { UiText.get(R.string.ui_wdtt_plus_nevernyy_port_servera) }
    require(password.isNotBlank()) { UiText.get(R.string.ui_wdtt_plus_ne_zadan_parol) }
    require(password.none { it == '\n' || it == '\r' }) { UiText.get(R.string.ui_wdtt_plus_nedopustimyy_simvol_v_parole) }
    val device = cfg.optString("device_id").ifBlank { deviceId }
    require(device.isNotBlank() && device.none { it == '\n' || it == '\r' }) { UiText.get(R.string.ui_wdtt_plus_nevernyy_identifikator_ustroystva) }
    val hashes = NativeSchema.hashesFrom(cfg).take(4)
    val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
    val accountMode = !teams && token.isNotBlank()
    require(teams || accountMode || hashes.isNotEmpty()) { UiText.get(R.string.ui_wdtt_plus_dobavte_heshi_vk_voydite_v_akkaunt_ili) }
    if (!teams && !accountMode) {
        require(hashes.all { it.length >= 16 && it.none { ch -> ch == ',' || ch.isWhitespace() } }) { UiText.get(R.string.ui_wdtt_plus_nekorrektnyy_hesh_zvonka) }
    }
    val maxWorkers = cfg.optInt("max_workers", 0).takeIf { it in 9..108 }?.let { it / 9 * 9 } ?: 108
    val workers = normalizeWorkers(cfg.optInt("workers", profile.workers), maxWorkers)
    val calls = when {
        teams -> emptyList()
        accountMode -> (1..((workers + 8) / 9).coerceIn(1, 4)).map { "account-group-$it" }
        else -> hashes
    }
    val fingerprint = cfg.optString("fingerprint", "firefox").ifBlank { "firefox" }
    require(fingerprint in setOf("firefox", "chrome", "safari", "ios", "android", "random")) { UiText.get(R.string.ui_wdtt_plus_nevernyy_otpechatok_tls) }
    val clientIds = cfg.optString("client_ids", "6287487,8202606").ifBlank { "6287487,8202606" }
    require(clientIds.matches(Regex("[0-9]+(?:,[0-9]+){0,15}"))) { UiText.get(R.string.ui_wdtt_plus_nevernyy_spisok_client_id) }
    val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
    require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_wdtt_plus_nevernyy_rezhim_kapchi) }
    val turnSni = cfg.optString("turn_sni", "ya.ru").trim().ifBlank { "ya.ru" }
    require(turnSni.length <= 253 && !turnSni.startsWith('.') && !turnSni.endsWith('.') && !turnSni.contains("..")) {
        UiText.get(R.string.ui_wdtt_plus_nevernyy_vneshniy_sni)
    }
    val tcpOnly = cfg.optBoolean("tcp_only", false)
    val rtMasque = cfg.optBoolean("rt_masque", false)
    val rtMasqueBootstrap = cfg.optBoolean("rt_masque_server_bootstrap", false)
    val vkCallsPreflight = if (cfg.has("vkcalls_preflight")) cfg.optBoolean("vkcalls_preflight", true) else true
    val args = JSONArray()
        .put("-peer").put(hostPort(host, port))
        .put("-startup-config-stdin=true")
        .put("-n").put(workers.toString())
        .put("-listen").put("127.0.0.1:$udpPort")
        .put("-transport-experiment").put("auto")
        .put("-mode").put("socks5")
        .put("-socks-listen").put("127.0.0.1:$socksPort")
        .put("-socks-udp=true")
        .put("-socks-auth=true")
        .put("-fingerprint").put(fingerprint)
        .put("-client-ids").put(clientIds)
        .put("-vkcalls-preflight=$vkCallsPreflight")
        .put("-turn-stream-first=$tcpOnly")
        .put("-connection-udp-backoff=0")
        .put("-rt-masque=$rtMasque")
        .put("-device-id").put(device)
        .put("-device-info").put(deviceInfoJson())
        .put("-config-first-start=true")
    if (teams) args.put("-vk-teams=true")
    if (turnSni.isNotBlank()) args.put("-turn-sni").put(turnSni)
    if (calls.size > 1) args.put("-hash-fallback=true")
    args.put("-captcha-mode").put(captcha)
    if (rtMasque && privateDir.isNotBlank()) {
        val state = File(privateDir, "wdttplus").apply { mkdirs() }
        args.put("-rt-masque-config").put(File(state, "rt-masque-v1.json").absolutePath)
        args.put("-rt-masque-accept-tos=true")
    }
    val start = JSONObject()
        .put("vk_hashes", calls.joinToString(","))
        .put("connection_password", password)
        .put("custom_vk_client_id", "")
        .put("custom_vk_client_secret", "")
        .put("socks_username", credentials.username)
        .put("socks_password", credentials.password)
    if (teams && privateDir.isNotBlank()) {
        val state = File(privateDir, "wdttplus/teams")
        require(state.isDirectory || state.mkdirs()) { UiText.get(R.string.ui_wdtt_plus_ne_udalos_sozdat_katalog_vk_teams) }
        val peer = hostPort(host, port)
        val digest = { value: String ->
            java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        }
        val id = digest("wdttplus/teams/id\u0000$peer\u0000$device\u0000$password")
            .take(16)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val secret = digest("wdttplus/teams/key\u0000$device\u0000$password\u0000$peer")
        start.put("teams_store", File(state, "$id.enc").absolutePath)
        start.put("teams_key", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(secret))
    }
    val o = JSONObject()
        .put("args", args)
        .put("hashes", JSONArray(calls))
        .put("masque_server_bootstrap", rtMasqueBootstrap)
        .put("start", start)
    if (accountMode) {
        o.put("turn_account", JSONObject().put("provider", "vk").put("token", token).put("device_id", device))
    }
    return o
}
