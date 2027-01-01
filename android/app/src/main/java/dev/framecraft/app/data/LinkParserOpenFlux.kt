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

internal fun fromOpenFlux(raw: String): Profile {
    val prefix = "openflux://v1/"
    require(raw.length <= 65536) { UiText.get(R.string.ui_openflux_ssylka_slishkom_dlinnaya) }
    val text = raw.substring(prefix.length)
    val fragment = text.indexOf('#').takeIf { it >= 0 }
    val bodyRaw = if (fragment != null) text.substring(0, fragment) else text
    val label = if (fragment != null) runCatching { decodeComponent(text.substring(fragment + 1)) }.getOrDefault("") else ""
    val body = normalizeOpenFluxBody(bodyRaw)
    val packed = b64dSafe(body) ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_nekorrektnyy_base64))
    val plain = inflateAny(packed) ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_ne_udalos_raspakovat_konfiguratsiyu))
    val o = JSONObject(String(plain, Charsets.UTF_8))
    val transports = o.optJSONArray("transports") ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_net_transports))
    require(transports.length() in 1..16) { UiText.get(R.string.ui_openflux_nedopustimoe_chislo_transportov) }
    val secret = o.optString("secret")
    val negotiate = o.optBoolean("negotiate", false)
    val mode = o.optString("mode")
    if (mode.isNotEmpty()) {
        require(mode == "stream" && transports.length() == 1 && !negotiate && secret.isEmpty()) { UiText.get(R.string.ui_openflux_nevernyy_stream_profil) }
    }
    if (transports.length() > 1) require(negotiate) { UiText.get(R.string.ui_openflux_neskolko_transportov_trebuyut_negotiate) }
    if (negotiate || secret.isNotEmpty()) require(secret.length >= 16) { UiText.get(R.string.ui_openflux_secret_koroche_16_simvolov) }
    val allowed = setOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")
    for (i in 0 until transports.length()) {
        val t = transports.optJSONObject(i) ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_nevernyy_transport))
        val type = t.optString("type")
        require(type in allowed) { UiText.get(R.string.ui_openflux_neizvestnyy_transport, type) }
        if (type == "direct") {
            require(t.optString("dial").isNotBlank() && negotiate) { UiText.get(R.string.ui_openflux_direct_trebuet_dial_i_negotiate) }
        } else if (type != "telemost") {
            require(t.optString("url").isNotBlank()) { UiText.get(R.string.ui_openflux_net_url_transporta, type) }
        }
    }
    val cfg = JSONObject(o.toString()).apply {
        remove("name"); remove("type"); remove("tag")
        if (optString("context") == "http://openflux") remove("context")
        if (optString("codec") == "batched") remove("codec")
    }
    val name = o.optString("name").ifBlank { o.optString("tag") }.ifBlank { label }.ifBlank { "OpenFlux" }
    var p = Profile(name = name, server = Server(password = secret), protocol = "openflux", method = "raw", carrierConfig = cfg.toString())
    for (i in 0 until transports.length()) {
        val t = transports.optJSONObject(i) ?: continue
        when (t.optString("type")) {
            "direct" -> {
                val (h, port) = splitHostPort(t.optString("dial"), 56000)
                p = p.copy(carrier = "direct", server = p.server.copy(host = h, port = port))
            }
            "boards" -> p = p.copy(carrier = "room-boards", room = Room(url = t.optString("url")))
            "yandex", "vyandex" -> p = p.copy(carrier = "room-yadocs", room = Room(url = t.optString("url")))
            "mailru" -> p = p.copy(carrier = "room-mailru", room = Room(url = t.optString("url")))
            "cupsonline" -> p = p.copy(carrier = "room-cups", room = Room(url = t.optString("url")))
            "avito" -> p = p.copy(carrier = "room-avito", room = Room(url = t.optString("url")))
            "telemost" -> p = p.copy(carrier = "telemost", room = Room(url = t.optString("url")))
        }
    }
    return p
}

private fun normalizeOpenFluxBody(s: String): String = buildString {
    for (c in s) when (c) {
        ' ', '\t', '\r', '\n', ' ', '​' -> {}
        '+' -> append('-')
        '/' -> append('_')
        else -> append(c)
    }
}.trimEnd('=')

internal fun fromOpenFluxKey(raw: String): Profile {
    val query = parseQuery(raw.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
    val encoded = query["data"] ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_key_net_data))
    val body = normalizeOpenFluxBody(decodeComponent(encoded))
    val packed = b64dSafe(body) ?: throw IllegalArgumentException(UiText.get(R.string.ui_openflux_key_nekorrektnyy_base64))
    val o = JSONObject(String(packed, Charsets.UTF_8))
    val name = o.optString("name").ifBlank { o.optString("tag") }.ifBlank { "OpenFlux Key" }
    val keys = listOf("transport", "doc_url", "doc_urls", "key_token", "control_url", "e2e_encryption", "max_token", "max_uid", "mtu")
    val cfg = JSONObject()
    for (k in keys) if (o.has(k)) cfg.put(k, o.get(k))
    if (!cfg.has("transport")) cfg.put("transport", "yandex")
    cfg.put("type", "openfluxkey")
    val transport = cfg.optString("transport").lowercase()
    require(transport in setOf("yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream")) {
        UiText.get(R.string.ui_openflux_key_neizvestnyy_transport)
    }
    val doc = cfg.optString("doc_url").ifBlank { cfg.optJSONArray("doc_urls")?.optString(0).orEmpty() }
    val host = runCatching { URI(doc).host }.getOrNull().orEmpty()
    return Profile(
        name = name,
        server = Server(host = host, port = 443),
        protocol = "openfluxkey",
        method = "raw",
        carrierConfig = cfg.toString(),
    )
}
