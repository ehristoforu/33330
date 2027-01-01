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

internal fun fromMrtt(raw: String): Profile {
    val body = raw.substring(7).trim()
    val plain = decryptCipherBody(body, "mrtt-chiper-key") ?: throw IllegalArgumentException(UiText.get(R.string.ui_mrtt_ne_udalos_rasshifrovat_ssylku))
    if (plain.contains("://") || (!plain.contains("host=") && !plain.contains("connect?"))) throw IllegalArgumentException(UiText.get(R.string.ui_mrtt_nevernyy_format))
    val q = parseQuery(if (plain.startsWith("connect?", true)) plain.substringAfter('?', "") else plain)
        .mapValues { decodeComponent(it.value) }
    val version = q["v"] ?: throw IllegalArgumentException(UiText.get(R.string.ui_mrtt_net_versii))
    require(version == "2" || version == "3") { UiText.get(R.string.ui_mrtt_nepodderzhivaemaya_versiya, version) }
    val host = q["host"]?.trim()?.trimStart('[')?.trimEnd(']').orEmpty()
    require(host.isNotBlank() && host !in setOf("0.0.0.0", "127.0.0.1", "::1", "localhost")) { UiText.get(R.string.ui_mrtt_nevernyy_host) }
    val port = q["peer"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException(UiText.get(R.string.ui_mrtt_net_peer))
    val secret = q["password"].orEmpty()
    val name = (q["name"] ?: "MRTT $host").take(100)
    val cfg = JSONObject().apply {
        put("type", "mrtt"); put("tag", name)
        put("server", host); put("server_port", port); put("password", secret)
        q["sa"]?.takeIf { it.isNotBlank() }?.let { put("server_access", it) }
        q["binding"]?.takeIf { it.isNotBlank() }?.let { put("binding", it) }
        put("workers", (q["workers"]?.toIntOrNull() ?: 9).coerceIn(1, 100))
        q["client"]?.toIntOrNull()?.takeIf { it in 1..65535 }?.let { put("client_port", it) }
        q["dk"]?.let { put("diag_key", it.take(512)) }
        var provider = "vk"
        val access = runCatching { JSONObject(q["sa"] ?: "") }.getOrNull()
        val binding = runCatching { JSONObject(q["binding"] ?: "") }.getOrNull()
        if (binding != null) {
            provider = binding.optString("selected").ifBlank { binding.optString("provider") }.ifBlank { "vk" }
            if (binding.has("server_selected")) put("use_server", binding.optBoolean("server_selected"))
        } else {
            if (access?.has("server_selected") == true) put("use_server", access.optBoolean("server_selected"))
            val p = access?.optString("prov").orEmpty()
            provider = if (p == "vk" || p == "max") p else if (q["max"] != null || q["transport"] == "max") "max" else "vk"
        }
        put("provider", provider)
        if (provider == "teams") put("prefer_teams", true)
    }
    return Profile(
        name = name,
        server = Server(host, port, 56003, secret),
        provider = if (providerOf(cfg) == "max") "max" else if (providerOf(cfg) == "teams") "vk-teams" else "vk",
        authMode = if (providerOf(cfg) == "teams") "guest" else "account",
        preferTeams = providerOf(cfg) == "teams",
        protocol = "mrtt", method = "raw",
        workers = cfg.optInt("workers", 9),
        carrierConfig = cfg.toString(),
    )
}

private fun providerOf(cfg: JSONObject): String = cfg.optString("provider", "vk")

internal fun fromFreeturn(raw: String): Profile {
    val packed = b64dSafe(raw.substring(11).trim()) ?: throw IllegalArgumentException(UiText.get(R.string.ui_freeturn_nekorrektnyy_base64))
    val o = JSONObject(String(packed, Charsets.UTF_8))
    if (o.has("v") && o.optInt("v") != 1) throw IllegalArgumentException(UiText.get(R.string.ui_freeturn_nepodderzhivaemaya_versiya))
    val (host, port) = splitHostPort(o.optString("peer"), 56000)
    require(host.isNotBlank()) { UiText.get(R.string.ui_freeturn_net_peer) }
    val provider = o.optString("provider").ifBlank { "vk" }
    val links = o.optString("vk").ifBlank { o.optString("links") }
    val preferTeams = o.optBoolean("prefer_teams") || o.optBoolean("teams") ||
        o.optString("vk_auth").equals("teams", true)
    val name = o.optString("name").ifBlank { "FreeTurn" }
    val cfg = JSONObject().apply {
        put("type", "freeturn"); put("name", name)
        put("server", host); put("server_port", port)
        put("provider", provider)
        put("hash_source", "manual")
        put("relay_transport", o.optString("transport").ifBlank { "tcp" })
        put("tunnel_mode", o.optString("mode").ifBlank { "udp" })
        put("bond", o.optBoolean("bond"))
        put("obf_profile", o.optString("obf").ifBlank { "none" })
        put("obf_key", o.optString("key"))
        put("obf_timing", o.optInt("timing"))
        put("client_id", o.optString("cid"))
        put("dns_mode", o.optString("dns").ifBlank { "auto" })
        put("dns_servers", o.optString("dnss"))
        put("manual_captcha", o.optBoolean("mcap"))
        put("links", links)
        put("wg_config", o.optString("wg"))
        if (o.optInt("n") != 0) put("threads", o.optInt("n"))
        if (o.optInt("spc") != 0) put("streams_per_cred", o.optInt("spc"))
        if (o.has("kcp")) put("kcp", o.get("kcp"))
        if (o.has("password")) put("password", o.optString("password"))
        if (preferTeams) put("prefer_teams", true)
    }
    return Profile(
        name = name,
        server = Server(host, port, 56003, o.optString("password")),
        carrier = if (provider == "direct") "direct" else "turn",
        provider = if (provider == "direct") "manual" else if (preferTeams) "vk-teams" else "vk",
        authMode = if (preferTeams) "guest" else "hashes",
        preferTeams = preferTeams,
        invite = links,
        protocol = "freeturn", method = "raw",
        carrierConfig = cfg.toString(),
    )
}
