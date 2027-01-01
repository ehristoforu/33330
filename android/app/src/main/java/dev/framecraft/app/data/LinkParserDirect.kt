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

internal fun fromTots(raw: String): Profile {
    require(raw.length <= 131072) { UiText.get(R.string.ui_tots_ssylka_slishkom_dlinnaya) }
    val body = raw.substringAfter("://").trim()
    require(body.isNotEmpty()) { UiText.get(R.string.ui_tots_pustaya_ssylka) }
    val obj = runCatching { JSONObject(String(decodeLinkBase64(body), Charsets.UTF_8)) }
        .getOrElse { throw IllegalArgumentException(UiText.get(R.string.ui_tots_nevernyy_json)) }
    require(obj.optInt("version", 0) == 1) { UiText.get(R.string.ui_tots_nepodderzhivaemaya_versiya_konfiguratsii) }
    val peer = obj.optString("peer").trim()
    require(peer.isNotEmpty()) { UiText.get(R.string.ui_tots_ne_zadan_server) }
    val webrtcPort = obj.optInt("webrtc_port", 0)
    val turnPort = obj.optInt("turn_port", 0)
    require(webrtcPort in 1..65535 && turnPort in 1..65535) { UiText.get(R.string.ui_tots_nevernye_porty) }
    val password = obj.optString("password")
    require(password.length >= 8) { UiText.get(R.string.ui_tots_parol_koroche_8_simvolov) }
    require(runCatching { java.util.UUID.fromString(obj.optString("device_id").trim()) }.isSuccess) {
        UiText.get(R.string.ui_tots_nevernyy_id_ustroystva)
    }
    val provider = obj.optString("provider", "vk").trim().lowercase()
    require(provider in setOf(
        "vk", "jazz", "ya-docs", "mail-docs", "cups", "max", "telemost",
        "wb-chat", "vk-workspace", "mine-turns", "dion",
    )) { UiText.get(R.string.ui_tots_neizvestnyy_provayder) }
    val providerData = obj.optJSONObject("provider_data")
        ?: throw IllegalArgumentException(UiText.get(R.string.ui_tots_dannye_provayderov_dolzhny_byt_json_obektom))
    obj.put("provider", provider)
    obj.put("provider_data", providerData)
    val mtu = obj.optInt("mtu", 1200).coerceIn(576, 1400)
    obj.put("mtu", mtu)
    val wrapper = JSONObject()
        .put("type", "tots")
        .put("config", obj)
        .put("workers", 1)
        .put("relay_only", false)
    return Profile(
        name = "ToTS · $peer",
        server = Server(peer, webrtcPort, turnPort, password),
        carrier = "turn",
        provider = provider,
        authMode = "guest",
        protocol = "tots",
        method = "raw",
        mode = "raw",
        workers = 1,
        carrierConfig = wrapper.toString(),
        mtu = mtu,
    )
}

internal fun fromJorey(raw: String): Profile {
    val body = raw.substringAfter("://").trim()
    require(body.length in 1..32768) { UiText.get(R.string.ui_jorey_nevernyy_razmer_ssylki) }
    val obj = runCatching { JSONObject(String(decodeLinkBase64(body), Charsets.UTF_8)) }
        .getOrElse { throw IllegalArgumentException(UiText.get(R.string.ui_jorey_nevernyy_json)) }
    require(obj.optInt("version", 0) == 1) { UiText.get(R.string.ui_jorey_nepodderzhivaemaya_versiya_konfiguratsii) }
    for (key in listOf("wss", "https", "tlsName", "seed", "caPem", "psk")) {
        require(obj.optString(key).isNotBlank()) { UiText.get(R.string.ui_jorey_otsutstvuet_pole, key) }
    }
    require(obj.optString("psk").trim().matches(Regex("[0-9a-fA-F]{64}"))) {
        UiText.get(R.string.ui_jorey_psk_dolzhen_byt_64_hex_simvola)
    }
    require(obj.optString("caPem").contains("BEGIN CERTIFICATE")) {
        UiText.get(R.string.ui_jorey_nevernyy_sertifikat_ca)
    }
    val wrapper = JSONObject().put("type", "jorey").put("config", obj)
    val wss = obj.optString("wss").trim()
    val host = wss.substringBeforeLast(':', wss).trim('[', ']')
    return Profile(
        name = "Jorey · ${host.ifBlank { UiText.get(R.string.ui_profil_9f0878) }}",
        server = Server(host, 443, 56003, ""),
        carrier = "turn",
        provider = "manual",
        authMode = "guest",
        protocol = "jorey",
        method = "raw",
        mode = "raw",
        carrierConfig = wrapper.toString(),
    )
}

internal fun fromSstp(raw: String): Profile {
    val uri = runCatching { URI(raw) }.getOrElse { throw IllegalArgumentException(UiText.get(R.string.ui_sstp_nevernaya_ssylka)) }
    val host = uri.host?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException(UiText.get(R.string.ui_sstp_net_servera))
    val port = if (uri.port == -1) 443 else uri.port
    require(port in 1..65535) { UiText.get(R.string.ui_sstp_nevernyy_port) }
    val userInfo = uri.rawUserInfo.orEmpty().substringBefore('?')
    val username = decodeComponent(userInfo.substringBefore(':')).trim()
    val password = decodeComponent(userInfo.substringAfter(':', ""))
    require(username.isNotEmpty() && password.isNotEmpty()) { UiText.get(R.string.ui_sstp_nuzhny_login_i_parol_7fa7cb) }
    val q = parseQuery(uri.rawQuery.orEmpty()).mapValues { decodeComponent(it.value) }
    val sni = q["sni"]?.trim().orEmpty()
    val insecure = q["insecure"]?.let { it == "1" || it.equals("true", true) } ?: false
    val serverDns = q["use_server_dns"]?.let { it == "1" || it.equals("true", true) } ?: false
    val name = uri.fragment?.let { decodeComponent(it) }.orEmpty()
    val cfg = JSONObject().put("type", "sstp").put("server", host).put("server_port", port)
        .put("username", username).put("password", password)
        .put("sni", sni).put("allow_insecure", insecure).put("use_server_dns", serverDns)
    return Profile(
        name = name.ifBlank { "SSTP $host" },
        server = Server(host = host, port = port, password = password),
        protocol = "sstp", method = "raw",
        turnUser = username,
        carrierConfig = cfg.toString(),
    )
}

internal fun fromAivpn(raw: String): Profile {
    val key = raw.trim()
    val bytes = b64dSafe(key.substring("aivpn://".length)) ?: throw IllegalArgumentException(UiText.get(R.string.ui_ai_profil_nekorrektnyy_base64))
    val payload = JSONObject(String(bytes, Charsets.UTF_8))
    val address = payload.optString("s").trim()
    require(payload.optString("k").isNotBlank() && address.isNotBlank()) { UiText.get(R.string.ui_ai_profil_nevernyy_klyuch) }
    val (host, port) = splitHostPort(address, 443)
    require(host.isNotBlank() && port in 1..65535) { UiText.get(R.string.ui_ai_profil_nevernyy_adres_servera) }
    val cfg = JSONObject().put("type", "aivpn").put("key", key).put("mask", "auto")
        .put("polymorphic", false).put("adaptive_level", 0)
    return Profile(
        name = UiText.get(R.string.ui_ai_profil_7b113d, host),
        server = Server(host = host, port = port),
        protocol = "aivpn", method = "raw",
        invite = key,
        carrierConfig = cfg.toString(),
    )
}

internal fun fromOlcrtc(raw: String): Profile {
    require(raw.length <= 16384) { UiText.get(R.string.ui_olcrtc_ssylka_slishkom_dlinnaya) }
    val text = raw.substring(9)
    val question = text.indexOf('?')
    val at = text.indexOf('@', question + 1)
    require(question >= 1 && at > question) { UiText.get(R.string.ui_olcrtc_nevernyy_format) }
    val hash = olcrtcKeyStart(text, at)
    require(hash > at) { UiText.get(R.string.ui_olcrtc_net_klyucha) }
    val provider = text.substring(0, question).trim().lowercase()
    val tail = text.substring(hash + 1)
    val dollar = tail.indexOf('$')
    val keyEnd = if (dollar < 0) tail.length else dollar
    val percent = tail.substring(0, keyEnd).indexOf('%')
    val key = tail.substring(0, if (percent < 0) keyEnd else percent).trim()
    require(key.matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_olcrtc_klyuch_dolzhen_byt_64_hex_simvola) }
    val room = decodeComponent(text.substring(at + 1, hash).trim())
    var spec = text.substring(question + 1, at).trim()
    val bracket = spec.indexOf('<')
    val opts = JSONObject()
    if (bracket >= 0) {
        require(spec.endsWith(">")) { UiText.get(R.string.ui_olcrtc_nevernye_options) }
        val query = spec.substring(bracket + 1, spec.length - 1)
        for ((k, v) in parseQuery(query)) {
            val option = decodeComponent(k).trim().lowercase()
            if (option !in setOf("video-bitrate", "video-hw")) opts.put(option, decodeComponent(v).trim())
        }
        spec = spec.substring(0, bracket).trim()
    }
    val transport = mapOf("dc" to "datachannel", "data" to "datachannel", "vp8" to "vp8channel", "sei" to "seichannel", "video" to "videochannel")[spec.lowercase()] ?: spec.lowercase()
    require(provider in setOf("jitsi", "telemost", "wbstream", "vkcalls", "vkteams", "mtslink", "dion", "salutejazz", "max", "ktalk")) { UiText.get(R.string.ui_olcrtc_neizvestnyy_provayder) }
    require(transport in setOf("datachannel", "vp8channel", "seichannel", "videochannel")) { UiText.get(R.string.ui_olcrtc_neizvestnyy_transport) }
    val name = if (dollar < 0) "" else decodeComponent(tail.substring(dollar + 1).trim())
    val cfg = JSONObject().apply {
        put("type", "olcrtc"); put("provider", provider); put("transport", transport)
        put("room", room); put("key", key); put("name", name)
        put("dns", "8.8.8.8:53")
        if (opts.length() > 0) put("options", opts)
        put("device_id", UUID.randomUUID().toString())
    }
    val url = if (room.startsWith("https://", true)) room else "https://$room"
    return if (provider == "telemost") {
        Profile(
            name = name.ifBlank { "Telemost" },
            carrier = "telemost",
            room = Room(url = if (room.startsWith("http", true)) room else "https://telemost.yandex.ru/j/$room"),
            server = Server(host = runCatching { URI(url).host }.getOrNull().orEmpty(), password = key),
            protocol = "olcrtc", method = "turn",
            carrierConfig = cfg.toString(),
        )
    } else {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty()
        Profile(
            name = name.ifBlank { "$provider / $transport" },
            provider = if (provider == "jitsi") "jitsi" else "manual",
            authMode = if (provider == "jitsi") "room" else "account",
            invite = room,
            jitsiRoom = room,
            server = Server(host = host, port = 443, password = key),
            protocol = "olcrtc", method = "turn",
            carrierConfig = cfg.toString(),
        )
    }
}

private fun olcrtcKeyStart(text: String, at: Int): Int {
    var i = text.indexOf('#', at + 1)
    val first = i
    while (i >= 0) {
        val end = i + 65
        if (end <= text.length && (i + 1 until end).all { text[it].isDigit() || text[it].lowercaseChar() in 'a'..'f' }) {
            val rest = text.substring(end).trimStart()
            if (rest.isEmpty() || rest[0] == '%' || rest[0] == '$') return i
        }
        i = text.indexOf('#', i + 1)
    }
    return first
}
