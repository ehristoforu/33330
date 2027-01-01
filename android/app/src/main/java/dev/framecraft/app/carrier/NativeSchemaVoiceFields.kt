package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal val qwdttFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    boolChoice("prefer_teams", UiText.get(R.string.ui_vhod_4c3fdc), UiText.get(R.string.ui_vhod_4c3fdc), teamsOptions),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "56000"),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    secret(
        "vk_access_token", "VK access token", UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_akkaunt_vk_ispolzuet_sobstvennye_zvonki_turn_voy),
        visible = { !schemaTeams(it) },
    ),
    choice(
        "mode", UiText.get(R.string.ui_rezhim_soedineniya), UiText.get(R.string.ui_protokol),
        options = choices("wg" to "WG", "raw" to "RAW"), default = "wg",
    ),
    number(
        "raw_port", UiText.get(R.string.ui_port_raw), UiText.get(R.string.ui_protokol), min = 1, max = 65535, default = "56003",
        visible = { it.optString("mode", "wg") == "raw" },
    ),
    number("direct_port", UiText.get(R.string.ui_port_direct), UiText.get(R.string.ui_protokol), min = 1, max = 65535, default = "56002"),
    choice(
        "turn_transport", UiText.get(R.string.ui_transport_turn), UiText.get(R.string.ui_transport),
        options = choices("udp" to "UDP", "tcp" to "TCP"), default = "tcp",
    ),
    choice(
        "obfs", UiText.get(R.string.ui_obfuskatsiya), UiText.get(R.string.ui_transport),
        options = choices("audio" to UiText.get(R.string.ui_audio), "video" to UiText.get(R.string.ui_video)), default = "audio",
    ),
    choice("captcha_mode", UiText.get(R.string.ui_obrabotka_kapchi), UiText.get(R.string.ui_transport), captchaOptions, "auto"),
    choice("go_dns", UiText.get(R.string.ui_dns_dlya_vk), UiText.get(R.string.ui_transport), goDnsOptions, "yandex"),
    choice(
        "vk_anon_path", UiText.get(R.string.ui_avtorizatsiya_vk), UiText.get(R.string.ui_transport),
        options = choices("vkcalls" to UiText.get(R.string.ui_zvonok_vk), "legacy" to UiText.get(R.string.ui_kapcha)), default = "vkcalls",
    ),
    slider("workers", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_kolichestvo_potokov_shag_9_primenyaetsya_pri_sle)),
    text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
    secret("diag_key", UiText.get(R.string.ui_klyuch_diagnostiki), UiText.get(R.string.ui_dopolnitelno)),
    text("custom_turn_ips", UiText.get(R.string.ui_servery_turn), UiText.get(R.string.ui_dopolnitelno), hint = UiText.get(R.string.ui_cherez_zapyatuyu_pusto_avtomaticheski)),
)

internal val csqttFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    boolChoice("prefer_teams", UiText.get(R.string.ui_vhod_4c3fdc), UiText.get(R.string.ui_vhod_4c3fdc), teamsOptions),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "46000"),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    multiline(
        "hashes", UiText.get(R.string.ui_heshi_vk_po_odnomu_v_stroke), UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_do_6_heshey_ne_nuzhny_dlya_vk_teams),
        array = true, visible = { !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_vklyuchaet_avtomaticheskiy_rezhim_auto_js),
        visible = { !schemaTeams(it) },
    ),
    choice(
        "hash_source", UiText.get(R.string.ui_istochnik_heshey), UiText.get(R.string.ui_vhod_4c3fdc),
        options = choices("manual" to UiText.get(R.string.ui_vruchnuyu), "auto_js" to "Auto JS"),
        default = "manual", visible = { !schemaTeams(it) },
    ),
    choice(
        "csqtt_version", UiText.get(R.string.ui_versiya_csqtt), UiText.get(R.string.ui_protokol),
        options = choices(
            "2.5.0" to "CSQTT 2.5.0",
            "2.5.3" to "CSQTTR 2.5.3",
            "2.1.9" to "CSQTT 2.1.9",
        ),
        default = "2.5.0",
    ),
    choice(
        "turn_transport", UiText.get(R.string.ui_transport_turn), UiText.get(R.string.ui_transport),
        options = choices("udp" to "UDP", "tcp_tls" to "TCP/TLS"), default = "udp",
    ),
    choice("srtp_mode", UiText.get(R.string.ui_rezhim_srtp), UiText.get(R.string.ui_transport), srtpOptions, "auto"),
    choice(
        "obfs", UiText.get(R.string.ui_obfuskatsiya), UiText.get(R.string.ui_transport),
        options = choices("unified" to UiText.get(R.string.ui_universalnaya), "audio" to UiText.get(R.string.ui_audio), "video" to UiText.get(R.string.ui_video)),
        default = "unified",
    ),
    choice("fingerprint", UiText.get(R.string.ui_otpechatok_tls), UiText.get(R.string.ui_transport), csqttFingerprints, "firefox"),
    choice(
        "vk_anon_path", UiText.get(R.string.ui_avtorizatsiya_vk), UiText.get(R.string.ui_transport),
        options = choices("vkcalls" to UiText.get(R.string.ui_zvonok_vk), "legacy" to UiText.get(R.string.ui_kapcha), "auto_js" to "Auto JS"),
        default = "vkcalls",
    ),
    choice("captcha_mode", UiText.get(R.string.ui_obrabotka_kapchi), UiText.get(R.string.ui_transport), captchaOptions, "auto"),
    slider("workers", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_znacheniya_5_ili_10_100_s_shagom_10)),
    text("client_ids", "Client ID VK", UiText.get(R.string.ui_dopolnitelno), placeholder = "8202606,6287487"),
    text("custom_turn_ips", UiText.get(R.string.ui_servery_turn), UiText.get(R.string.ui_dopolnitelno)),
    text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
    secret("diag_key", UiText.get(R.string.ui_klyuch_diagnostiki), UiText.get(R.string.ui_dopolnitelno)),
)

internal val wdttPlusFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    boolChoice("prefer_teams", UiText.get(R.string.ui_vhod_4c3fdc), UiText.get(R.string.ui_vhod_4c3fdc), teamsOptions),
    choice(
        "engine", UiText.get(R.string.ui_dvizhok), UiText.get(R.string.ui_vhod_4c3fdc),
        options = engineOptions, default = "qwdtt",
        hint = UiText.get(R.string.ui_dlya_ssylok_wdtt_starogo_formata),
        visible = { it.optBoolean("legacy") },
    ),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "56000"),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    multiline(
        "hashes", UiText.get(R.string.ui_heshi_vk_po_odnomu_v_stroke), UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_do_4_heshey_ne_nuzhny_dlya_vk_teams),
        array = true, visible = { !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_turn_iz_privyazannogo_akkaunta_vk),
        visible = { !schemaTeams(it) },
    ),
    choice(
        "mode", UiText.get(R.string.ui_rezhim_qwdtt), UiText.get(R.string.ui_protokol),
        options = choices("wg" to "WG", "raw" to "RAW"), default = "wg",
        hint = UiText.get(R.string.ui_kogda_profil_rabotaet_na_dvizhke_qwdtt),
        visible = { it.optBoolean("legacy") && it.optString("engine", "qwdtt") == "qwdtt" },
    ),
    number(
        "raw_port", UiText.get(R.string.ui_port_raw), UiText.get(R.string.ui_protokol), min = 1, max = 65535, default = "56003",
        visible = { it.optBoolean("legacy") && it.optString("engine", "qwdtt") == "qwdtt" },
    ),
    number("wg_port", UiText.get(R.string.ui_port_wg), UiText.get(R.string.ui_protokol), min = 1, max = 65535, default = "56001"),
    number("local_port", UiText.get(R.string.ui_lokalnyy_port), UiText.get(R.string.ui_protokol), min = 1, max = 65535, default = "9000"),
    slider("workers", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_kolichestvo_potokov_shag_9_do_108)),
    choice(
        "tcp_only", UiText.get(R.string.ui_transport), UiText.get(R.string.ui_transport),
        options = choices(
            "false" to UiText.get(R.string.ui_udp_i_tcp),
            "true" to UiText.get(R.string.ui_tolko_turn_tls_tcp_i_masque_http_2),
        ),
        default = "false",
    ),
    text("turn_sni", UiText.get(R.string.ui_vneshniy_sni), UiText.get(R.string.ui_transport), placeholder = "ya.ru"),
    choice(
        "rt_masque", UiText.get(R.string.ui_rezerv_warp_masque), UiText.get(R.string.ui_transport),
        options = choices(
            "false" to UiText.get(R.string.ui_vyklyuchen),
            "true" to UiText.get(R.string.ui_vklyuchen_prinimayu_usloviya_cloudflare),
        ),
        default = "false",
    ),
    boolField("rt_masque_server_bootstrap", UiText.get(R.string.ui_zagruzka_cherez_server), UiText.get(R.string.ui_transport)),
    choice("captcha_mode", UiText.get(R.string.ui_obrabotka_kapchi), UiText.get(R.string.ui_transport), captchaOptions, "auto"),
    choice("fingerprint", UiText.get(R.string.ui_otpechatok_tls), UiText.get(R.string.ui_transport), tarvisFingerprints, "firefox"),
    text("client_ids", "Client ID VK", UiText.get(R.string.ui_transport), placeholder = "6287487,8202606"),
    boolField("vkcalls_preflight", UiText.get(R.string.ui_proverka_vk_calls_pered_podklyucheniem), UiText.get(R.string.ui_transport), default = true),
    text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
    number("max_workers", UiText.get(R.string.ui_maksimum_potokov), UiText.get(R.string.ui_dopolnitelno), min = 0, max = 108, default = "0"),
)
