package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun fromQwdtt(raw: String): Profile {
    val low = raw.lowercase()
    if (low.startsWith("wdtt://connect?")) {
        val q = parseQuery(raw.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
        val host = q["host"].orEmpty().trim()
        require(host.isNotEmpty()) { UiText.get(R.string.ui_wdtt_net_host) }
        val dtls = q["dtls"]?.toIntOrNull() ?: q["peer"]?.toIntOrNull() ?: 56000
        val wg = q["wg"]?.toIntOrNull() ?: 56001
        val local = q["local"]?.toIntOrNull() ?: 9000
        val password = q["password"].orEmpty()
        val hashes = q["hashes"].orEmpty()
        val name = q["name"]?.takeIf { it.isNotBlank() } ?: "WDTT Plus $host"
        val cfg = JSONObject().apply {
            put("type", "wdttplus")
            put("name", name)
            put("server", host)
            put("server_port", dtls)
            put("password", password)
            put("hashes", hashes)
            put("wg_port", wg)
            put("local_port", local)
            put("workers", 18)
        }
        return Profile(
            name = name,
            server = Server(host, dtls, 56003, password),
            provider = "vk-anon",
            authMode = "hashes",
            invite = hashes,
            protocol = "wdttplus",
            method = "raw",
            mode = "raw",
            carrierConfig = cfg.toString(),
        )
    }
    if (low.startsWith("wdtt://")) {
        val value = raw.substring(7)
        val main = value.substringBefore('#')
        val label = if (value.contains('#')) decodeComponent(value.substringAfter('#')) else ""
        if (':' !in main) {
            val bytes = b64dSafe(main) ?: throw IllegalArgumentException(UiText.get(R.string.ui_wdtt_nekorrektnaya_ssylka))
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            fun text(vararg keys: String) = keys.map { json.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val dtls = if (json.has("dtls")) json.optInt("dtls") else 56000
            require(text("ip", "add").isNotEmpty() && dtls in 1..65535) { UiText.get(R.string.ui_wdtt_net_adresa) }
            val peer = text("ip", "add")
            val cfg = JSONObject().apply {
                put("type", "qwdtt"); put("legacy", true)
                put("peer", "$peer:$dtls"); put("wg_port", dtls + 1); put("local_port", 9000)
                put("password", text("pass", "id")); put("hashes", text("hash")); put("tag", text("name", "ps", "vpn"))
                if (text("did").isNotEmpty()) put("device_id", text("did"))
            }
            return Profile(
                name = cfg.optString("tag").ifBlank { label }.ifBlank { "WDTT $peer" },
                server = Server(peer, dtls, 56003, cfg.optString("password")),
                provider = "vk-anon", authMode = "hashes",
                invite = cfg.optString("hashes"),
                protocol = "qwdtt", method = "raw", mode = "wg",
                carrierConfig = cfg.toString(),
            )
        }
        val parts = main.split(':')
        require(parts.size in 5..6) { UiText.get(R.string.ui_wdtt_ozhidaetsya_host_port_wg_local_password_has) }
        val dtls = parts[1].toIntOrNull() ?: throw IllegalArgumentException(UiText.get(R.string.ui_wdtt_nevernyy_port))
        val wg = parts[2].toIntOrNull() ?: throw IllegalArgumentException(UiText.get(R.string.ui_wdtt_nevernyy_wg_port))
        val local = parts[3].toIntOrNull() ?: throw IllegalArgumentException(UiText.get(R.string.ui_wdtt_nevernyy_lokalnyy_port))
        val password = decodeComponent(parts[4])
        val hashes = if (parts.size == 6) decodeComponent(parts[5]) else ""
        val cfg = JSONObject().apply {
            put("type", "qwdtt"); put("legacy", true)
            put("peer", "${parts[0]}:$dtls")
            put("wg_port", if (wg == 0) dtls + 1 else wg)
            put("local_port", if (local == 0) 9000 else local)
            put("password", password); put("hashes", hashes); put("tag", label)
        }
        return Profile(
            name = label.ifBlank { "WDTT ${parts[0]}" },
            server = Server(parts[0], dtls, 56003, password),
            provider = "vk-anon", authMode = "hashes",
            invite = hashes,
            protocol = "qwdtt", method = "raw", mode = "wg",
            carrierConfig = cfg.toString(),
        )
    }
    val normalized = raw.replaceFirst(Regex("(?i)^qwdtt:config"), "qwdtt://config")
    val query = parseQuery(normalized.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
    val peer = query["peer"] ?: throw IllegalArgumentException(UiText.get(R.string.ui_qwdtt_net_peer))
    val (host, port) = splitHostPort(peer, 56000)
    val rawPort = query["raw"]?.toIntOrNull() ?: query["raw_port"]?.toIntOrNull() ?: 56003
    val hashes = query["hashes"] ?: query["vkHashes"] ?: ""
    val name = query["name"]?.takeIf { it.isNotBlank() } ?: "qWDTT"
    val preferRaw = query["prefer_teams"] ?: query["teams"] ?: query["vk_auth"] ?: query["vk-auth"]
    val preferTeams = preferRaw?.let { it == "1" || it.equals("true", true) || it.equals("teams", true) } == true
    val cfg = JSONObject().apply {
        put("type", "qwdtt")
        for ((k, v) in query) {
            if (k !in setOf("vk_access_token", "token", "max_token", "prefer_teams", "teams", "vk_auth", "vk-auth")) {
                put(k, v)
            }
        }
        if (preferTeams) put("prefer_teams", true)
    }
    return Profile(
        name = name,
        server = Server(host, port, rawPort, query["pass"] ?: query["password"].orEmpty()),
        provider = if (preferTeams) "vk-teams" else "vk",
        authMode = if (preferTeams) "guest" else "account",
        preferTeams = preferTeams,
        invite = hashes,
        protocol = "qwdtt",
        method = "raw",
        mode = when (query["mode"].orEmpty().lowercase()) {
            "raw", "rawtun" -> "raw"
            else -> "wg"
        },
        workers = query["workers"]?.toIntOrNull() ?: 9,
        obfs = if (query["obfs"] == "video") "rtp-srtp" else "rtp-chacha",
        vkAccessToken = query["vk_access_token"] ?: query["token"].orEmpty(),
        maxToken = query["max_token"].orEmpty(),
        carrierConfig = cfg.toString(),
    )
}

internal fun fromCsqtt(raw: String): Profile {
    val body = raw.substring(8).trim()
    if (body.startsWith("connect?", ignoreCase = true)) {
        return csqttFromQuery(parseQuery(body.substringAfter('?', "")))
    }
    val decrypted = decryptCipherBody(body, "csqtt-chiper-key")
    if (decrypted != null && (decrypted.contains("host=") || decrypted.contains("connect?"))) {
        val candidate = when {
            decrypted.startsWith("csqtt://connect?", true) -> decrypted.substringAfter('?', "")
            decrypted.startsWith("connect?", true) -> decrypted.substringAfter('?', "")
            decrypted.startsWith("csqtt://", true) -> decrypted.substring(8).substringAfter('?', "")
            else -> decrypted.substringAfter('?', decrypted)
        }
        return csqttFromQuery(parseQuery(candidate))
    }
    val rest = if (body.contains('@')) body.substringAfterLast('@') else body
    val secret = if (body.contains('@')) body.substringBeforeLast('@') else ""
    val (host, port) = splitHostPort(rest, 46000)
    require(host.isNotBlank()) { UiText.get(R.string.ui_csqtt_nekorrektnaya_ssylka) }
    return Profile(
        name = "CSQTT $host",
        server = Server(host, port, 56003, secret),
        provider = "vk", authMode = "account",
        protocol = "csqtt", method = "raw",
        carrierConfig = JSONObject().put("type", "csqtt").put("server", host).put("server_port", port).put("password", secret).toString(),
    )
}

private fun csqttFromQuery(q: Map<String, String>): Profile {
    fun v(k: String) = decodeComponent(q[k] ?: "").trim()
    val version = v("v").ifBlank { "2" }
    require(version == "2") { UiText.get(R.string.ui_csqtt_nepodderzhivaemaya_versiya_ssylki, version) }
    val host = v("host")
    require(host.isNotBlank()) { UiText.get(R.string.ui_csqtt_net_host) }
    val port = v("peer").toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException(UiText.get(R.string.ui_csqtt_net_peer))
    val password = v("password")
    val hashes = parseHashes(q["hashes"]).take(6)
    val token = v("token")
    require(!(hashes.isNotEmpty() && token.isNotEmpty())) { UiText.get(R.string.ui_csqtt_token_i_hashes_vzaimoisklyuchayuschie) }
    require(token.isEmpty() || token.none(Char::isWhitespace)) { UiText.get(R.string.ui_csqtt_nevernyy_token) }
    val name = v("name").ifBlank { v("remark") }.ifBlank { "CSQTT $host" }
    val csqttVersion = v("csqtt_version").ifBlank { "2.5.0" }
    val preferTeams = v("prefer_teams").let { it == "1" || it.equals("true", true) || it.equals("teams", true) } ||
        v("teams").let { it == "1" || it.equals("true", true) } ||
        v("vk_auth").equals("teams", true) ||
        v("vk-auth").equals("teams", true)
    val cfg = JSONObject().apply {
        put("type", "csqtt"); put("tag", name)
        put("server", host); put("server_port", port); put("password", password)
        put("hashes", JSONArray(hashes))
        put("hash_source", if (token.isNotEmpty()) "auto_js" else "manual")
        put("vk_anon_path", if (token.isNotEmpty()) "auto_js" else "vkcalls")
        put("csqtt_version", csqttVersion)
        v("device_id").takeIf { it.isNotBlank() }?.let { put("device_id", it) }
        put("turn_transport", v("turn_transport").ifBlank { "udp" })
        put("srtp_mode", v("srtp_mode").ifBlank { "auto" })
        put("obfs", "unified")
        if (preferTeams) put("prefer_teams", true)
    }
    return Profile(
        name = name,
        server = Server(host, port, 56003, password),
        provider = if (preferTeams) "vk-teams" else "vk",
        authMode = if (preferTeams) "guest" else "account",
        preferTeams = preferTeams,
        invite = hashes.joinToString(","),
        protocol = "csqtt", method = "raw",
        vkAccessToken = token,
        workers = v("workers").toIntOrNull() ?: 10,
        carrierConfig = cfg.toString(),
    )
}
