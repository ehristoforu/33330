package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal val s3Fields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("storage.endpoint", UiText.get(R.string.ui_adres_hranilischa_endpoint), UiText.get(R.string.ui_hranilische)),
    text("storage.region", UiText.get(R.string.ui_region), UiText.get(R.string.ui_hranilische), default = "ru-central1"),
    text("storage.bucket", UiText.get(R.string.ui_korzina_bucket), UiText.get(R.string.ui_hranilische)),
    text("storage.prefix", UiText.get(R.string.ui_prefiks), UiText.get(R.string.ui_hranilische), default = "framecraft"),
    text("storage.sessionsDir", UiText.get(R.string.ui_katalog_sessiy), UiText.get(R.string.ui_hranilische), default = "sessions"),
    secret("storage.accessKey", "Access Key", UiText.get(R.string.ui_hranilische)),
    secret("storage.secretKey", "Secret Key", UiText.get(R.string.ui_hranilische)),
    number("tuning.pollIntervalMs", UiText.get(R.string.ui_opros_hranilischa_ms), UiText.get(R.string.ui_tyuning), default = "100", min = 0),
    number("tuning.writeIntervalMs", UiText.get(R.string.ui_zapis_v_hranilische_ms), UiText.get(R.string.ui_tyuning), default = "80", min = 0),
    number("tuning.idleTimeoutSec", UiText.get(R.string.ui_taym_aut_prostoya_s), UiText.get(R.string.ui_tyuning), default = "3600", min = 0),
    number("tuning.maxFileSizeBytes", UiText.get(R.string.ui_naibolshiy_obekt_bayt), UiText.get(R.string.ui_tyuning), default = "16777216", min = 0),
    jsonField("tuning", UiText.get(R.string.ui_drugie_parametry_tyuninga_json), UiText.get(R.string.ui_dopolnitelno)),
    jsonField("storage", UiText.get(R.string.ui_drugie_parametry_hranilischa_json), UiText.get(R.string.ui_dopolnitelno)),
)

internal val aivpnFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("key", UiText.get(R.string.ui_klyuch_podklyucheniya), UiText.get(R.string.ui_protokol)),
    choice("mask", UiText.get(R.string.ui_profil_trafika), UiText.get(R.string.ui_protokol), aivpnMasks, "auto"),
    boolField("polymorphic", UiText.get(R.string.ui_polimorfnyy_profil_na_osnove_vybrannogo), UiText.get(R.string.ui_protokol)),
    number("adaptive_level", UiText.get(R.string.ui_uroven_adaptatsii), UiText.get(R.string.ui_protokol), default = "0", min = 0, max = 3),
    text("dns", UiText.get(R.string.ui_dns_cherez_zapyatuyu_90f1c4), UiText.get(R.string.ui_protokol), placeholder = "1.1.1.1,8.8.8.8"),
)

internal val sstpFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "443"),
    text("username", UiText.get(R.string.ui_imya_polzovatelya), UiText.get(R.string.ui_server)),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    text("sni", "SNI (Server Name)", UiText.get(R.string.ui_protokol)),
    boolField("allow_insecure", UiText.get(R.string.ui_razreshit_nedoverennyy_sertifikat), UiText.get(R.string.ui_protokol)),
    boolField("use_server_dns", UiText.get(R.string.ui_ispolzovat_dns_servera), UiText.get(R.string.ui_protokol)),
)

internal val totsProviders = choices(
    "vk" to "VK Calls",
    "vk-workspace" to "VK WorkSpace",
    "jazz" to "SaluteJazz",
    "ya-docs" to UiText.get(R.string.ui_yandeks_dokumenty),
    "mail-docs" to UiText.get(R.string.ui_mail_ru_dokumenty),
    "cups" to "Cups",
    "max" to "MAX",
    "telemost" to UiText.get(R.string.ui_telemost),
    "wb-chat" to "WB Chat",
    "mine-turns" to UiText.get(R.string.ui_svoi_turn),
    "dion" to "Dion",
)

internal val totsFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("config.peer", UiText.get(R.string.ui_server_ip), UiText.get(R.string.ui_server)),
    number("config.webrtc_port", UiText.get(R.string.ui_port_webrtc), UiText.get(R.string.ui_server), min = 1, max = 65535),
    number("config.turn_port", UiText.get(R.string.ui_port_turn), UiText.get(R.string.ui_server), min = 1, max = 65535),
    secret("config.password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    text("config.device_id", UiText.get(R.string.ui_id_ustroystva_uuid), UiText.get(R.string.ui_server)),
    choice("config.provider", UiText.get(R.string.ui_osnovnoy_provayder), UiText.get(R.string.ui_provaydery), totsProviders, "vk"),
    jsonField(
        "config.provider_data", UiText.get(R.string.ui_dannye_provayderov_json), UiText.get(R.string.ui_provaydery),
        hint = UiText.get(R.string.ui_obekt_po_imenam_provayderov_vk_jazz_ya_docs_mail),
    ),
    slider("workers", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_kolichestvo_potokov_1_256)),
    jsonField(
        "workers_percent", UiText.get(R.string.ui_raspredelenie_potokov_json), UiText.get(R.string.ui_potoki),
        hint = UiText.get(R.string.ui_neobyazatelno_naprimer_vk_50_jazz_50_summa_100),
    ),
    boolField("relay_only", UiText.get(R.string.ui_tolko_relay_provaydery), UiText.get(R.string.ui_protokol)),
    text("egress_interface", UiText.get(R.string.ui_setevoy_interfeys_neobyazatelno), UiText.get(R.string.ui_protokol)),
    boolField("no_egress_pinning", UiText.get(R.string.ui_ne_privyazyvat_ishodyaschiy_interfeys), UiText.get(R.string.ui_protokol)),
    text("wb_session_file", UiText.get(R.string.ui_fayl_sessii_wb_chat), UiText.get(R.string.ui_fayly), hint = UiText.get(R.string.ui_otnositelno_kataloga_prilozheniya_ili_absolyutny), placeholder = "session.wb-session"),
    text("max_turn_file", UiText.get(R.string.ui_fayl_turn_max), UiText.get(R.string.ui_fayly), placeholder = "max-turn.json"),
    text("dion_session_file", UiText.get(R.string.ui_fayl_sessii_dion), UiText.get(R.string.ui_fayly), placeholder = "dion-session.json"),
    text("dion_turn_file", UiText.get(R.string.ui_fayl_turn_dion), UiText.get(R.string.ui_fayly), placeholder = "dion-turn.json"),
)

internal val joreyFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("config.wss", UiText.get(R.string.ui_adres_wss), UiText.get(R.string.ui_server), placeholder = "host:4141"),
    text("config.https", UiText.get(R.string.ui_adres_https), UiText.get(R.string.ui_server), placeholder = "host:4142"),
    text("config.tlsName", UiText.get(R.string.ui_imya_tls_sertifikata), UiText.get(R.string.ui_server), placeholder = "localhost"),
    text("config.seed", UiText.get(R.string.ui_sid_strategii), UiText.get(R.string.ui_protokol)),
    multiline(
        "config.caPem", UiText.get(R.string.ui_sertifikat_ca_pem), UiText.get(R.string.ui_protokol),
        hint = UiText.get(R.string.ui_publichnyy_sertifikat_servera_jorey),
    ),
    secret("config.psk", "PSK (64 hex)", UiText.get(R.string.ui_protokol)),
    text("config.clientId", UiText.get(R.string.ui_id_klienta_neobyazatelno), UiText.get(R.string.ui_protokol)),
)
