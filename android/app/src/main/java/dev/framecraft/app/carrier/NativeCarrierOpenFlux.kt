package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun openfluxConfig(profile: Profile): JSONObject {
    val o = saved(profile) ?: error(UiText.get(R.string.ui_profil_openflux_dolzhen_byt_importirovan_iz_ssyl))
    val transports = o.optJSONArray("transports") ?: error(UiText.get(R.string.ui_openflux_net_transports))
    require(transports.length() in 1..16) { UiText.get(R.string.ui_openflux_nedopustimoe_chislo_transportov) }
    val negotiate = o.optBoolean("negotiate", false)
    if (transports.length() > 1) require(negotiate) { UiText.get(R.string.ui_openflux_neskolko_transportov_trebuyut_negotiate) }
    val secret = o.optString("secret")
    if (negotiate) require(secret.length >= 16) { UiText.get(R.string.ui_openflux_secret_koroche_16_simvolov) }
    o.remove("type"); o.remove("name"); o.remove("tag")
    for (kind in listOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")) {
        o.remove("transport_$kind")
    }
    return o
}

internal fun openfluxKeyConfig(profile: Profile): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    o.remove("type"); o.remove("name"); o.remove("tag")
    val transport = o.optString("transport").ifBlank { "yandex" }.lowercase()
    o.put("transport", transport)
    require(transport in setOf("yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream")) {
        UiText.get(R.string.ui_openflux_key_neizvestnyy_transport)
    }
    if (transport == "max") {
        require(o.optString("max_token").isNotBlank() && o.optString("max_uid", "0").toLongOrNull() != 0L) {
            UiText.get(R.string.ui_openflux_key_dlya_max_nuzhny_token_i_id)
        }
        o.remove("doc_url"); o.remove("doc_urls")
    } else {
        o.remove("max_token"); o.remove("max_uid")
        val docs = o.optJSONArray("doc_urls")
        if (transport != "yandex_multistream" && o.optString("doc_url").isBlank() && docs != null && docs.length() == 1) {
            o.put("doc_url", docs.optString(0).trim())
        }
    }
    if (o.optBoolean("e2e_encryption") && o.optString("key_token").isBlank()) {
        error(UiText.get(R.string.ui_openflux_key_dlya_skvoznogo_shifrovaniya_nuzhen))
    }
    return o
}

internal fun olcrtcConfig(profile: Profile, deviceId: String): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    o.put("type", "olcrtc")
    if (o.optString("provider").isBlank()) o.put("provider", "jitsi")
    if (o.optString("transport").isBlank()) o.put("transport", "datachannel")
    if (o.optString("dns").isBlank()) o.put("dns", "8.8.8.8:53")
    if (o.optString("device_id").isBlank()) o.put("device_id", deviceId)
    if (o.optString("name").isBlank() && profile.name.isNotBlank()) o.put("name", profile.name)
    if (o.optString("key").isBlank() && profile.server.password.isNotBlank()) o.put("key", profile.server.password)
    if (o.optString("room").isBlank()) o.put("room", profile.room.url.ifBlank { profile.jitsiRoom })
    val provider = o.optString("provider", "jitsi").lowercase()
    val transport = o.optString("transport", "datachannel").lowercase()
    require(provider in setOf("jitsi", "telemost", "wbstream", "vkcalls", "vkteams", "mtslink", "dion", "salutejazz", "max", "ktalk")) {
        UiText.get(R.string.ui_olcrtc_neizvestnyy_provayder)
    }
    require(transport in setOf("datachannel", "vp8channel", "seichannel", "videochannel")) { UiText.get(R.string.ui_olcrtc_neizvestnyy_transport) }
    require(provider !in setOf("vkcalls", "vkteams", "mtslink", "dion") || transport == "vp8channel") {
        UiText.get(R.string.ui_olcrtc_dlya_etogo_servisa_nuzhen_transport_vp8ch)
    }
    require(provider !in setOf("salutejazz", "max", "ktalk") || transport == "datachannel") {
        UiText.get(R.string.ui_olcrtc_dlya_etogo_servisa_nuzhen_transport_datac)
    }
    require(provider != "telemost" || transport !in setOf("datachannel", "seichannel")) {
        UiText.get(R.string.ui_olcrtc_telemost_ne_podderzhivaet_vybrannyy_trans)
    }
    require(provider != "max" || o.optString("token").isNotBlank()) { UiText.get(R.string.ui_olcrtc_dlya_max_nuzhen_token) }
    require(provider != "wbstream" || transport != "datachannel" || o.optString("token").isNotBlank()) {
        UiText.get(R.string.ui_olcrtc_dlya_wb_stream_nuzhen_token)
    }
    require(o.optString("room").isNotBlank()) { UiText.get(R.string.ui_olcrtc_ne_zadana_komnata) }
    require(o.optString("key").matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_olcrtc_klyuch_dolzhen_byt_64_hex_simvola) }
    return o
}

internal fun joreyConfig(profile: Profile, socksPort: Int, udpPort: Int): JSONObject {
    val wrapper = saved(profile) ?: error(UiText.get(R.string.ui_jorey_importiruyte_ssylku_jorey))
    val config = wrapper.optJSONObject("config")
        ?: runCatching { JSONObject(wrapper.optString("config")) }.getOrNull()
        ?: error(UiText.get(R.string.ui_jorey_net_konfiguratsii))
    val canonical = JSONObject(config.toString())
    val wss = canonical.optString("wss").trim()
    val https = canonical.optString("https").trim()
    val tlsName = canonical.optString("tlsName").trim()
    val seed = canonical.optString("seed").trim()
    val caPem = canonical.optString("caPem").trim()
    val psk = canonical.optString("psk").trim()
    require(wss.isNotBlank() && https.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadany_adresa_wss_i_https) }
    require(tlsName.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadano_imya_tls) }
    require(seed.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadan_sid) }
    require(caPem.contains("BEGIN CERTIFICATE")) { UiText.get(R.string.ui_jorey_nevernyy_sertifikat_ca) }
    require(psk.matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_jorey_psk_dolzhen_byt_64_hex_simvola) }
    canonical.put("version", canonical.optInt("version", 1))
    canonical.put("wss", wss)
    canonical.put("https", https)
    canonical.put("tlsName", tlsName)
    canonical.put("seed", seed)
    canonical.put("caPem", caPem)
    canonical.put("psk", psk)
    if (canonical.optString("clientId").isBlank()) canonical.remove("clientId")
    val link = "jorey://" + java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(canonical.toString().toByteArray(Charsets.UTF_8))
    return JSONObject()
        .put("type", "jorey")
        .put("link", link)
        .put("socks_port", socksPort)
        .put("udp_port", udpPort)
}
