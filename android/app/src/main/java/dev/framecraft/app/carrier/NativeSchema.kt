package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

enum class NativeFieldKind { TEXT, SECRET, MULTILINE, NUMBER, BOOL, CHOICE, JSON, SLIDER }

data class NativeChoice(val value: String, val label: String)

data class NativeField(
    val key: String,
    val title: String,
    val kind: NativeFieldKind = NativeFieldKind.TEXT,
    val section: String = UiText.get(R.string.ui_osnovnoe),
    val hint: String = "",
    val placeholder: String = "",
    val choices: List<NativeChoice> = emptyList(),
    val defaultValue: String = "",
    val array: Boolean = false,
    val booleanValue: Boolean = false,
    val min: Int? = null,
    val max: Int? = null,
    val visible: (JSONObject) -> Boolean = { true },
)

private fun text(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    placeholder: String = "",
    default: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.TEXT,
    section = section,
    hint = hint,
    placeholder = placeholder,
    defaultValue = default,
    visible = visible,
)

private fun secret(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.SECRET, section, hint, visible = visible)

private fun multiline(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    placeholder: String = "",
    array: Boolean = false,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.MULTILINE, section, hint, placeholder, array = array, visible = visible)

private fun number(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    default: String = "",
    min: Int? = null,
    max: Int? = null,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.NUMBER, section, hint, defaultValue = default, min = min, max = max, visible = visible)

private fun boolField(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    default: Boolean = false,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.BOOL, section, hint, defaultValue = default.toString(), visible = visible)

private fun boolChoice(
    key: String,
    title: String,
    section: String,
    options: List<Pair<String, String>>,
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.CHOICE,
    section = section,
    hint = hint,
    choices = options.map { NativeChoice(it.first, it.second) },
    defaultValue = options.firstOrNull()?.first.orEmpty(),
    booleanValue = true,
    visible = visible,
)

private fun choice(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    options: List<Pair<String, String>>,
    default: String = "",
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.CHOICE,
    section = section,
    hint = hint,
    choices = options.map { NativeChoice(it.first, it.second) },
    defaultValue = default.ifBlank { options.firstOrNull()?.first.orEmpty() },
    visible = visible,
)

private fun jsonField(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_dopolnitelno),
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.JSON, section, hint, visible = visible)

private fun slider(key: String, title: String, section: String, hint: String = "") =
    NativeField(key, title, NativeFieldKind.SLIDER, section, hint)

private fun choices(vararg values: Pair<String, String>) = values.toList()

private fun stringAt(cfg: JSONObject, path: String, default: String = ""): String =
    NativeSchema.getPath(cfg, path)?.toString() ?: default

private val teamsOptions = choices(
    "false" to UiText.get(R.string.ui_akkaunt_vk),
    "true" to UiText.get(R.string.ui_vk_teams_bez_akkaunta),
)

private val captchaOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski_s_oknom_brauzera_pri_neudache),
    "wv" to UiText.get(R.string.ui_okno_brauzera),
    "rjs" to UiText.get(R.string.ui_avtomaticheski),
)

private val srtpOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski),
    "wrap" to "WRAP-SRTP",
    "dtls" to "DTLS-SRTP",
)

private val tarvisFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "ios" to "iOS",
    "android" to "Android",
    "random" to UiText.get(R.string.ui_sluchaynyy),
)

private val csqttFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "edge" to "Edge",
    "opera" to "Opera",
)

private val goDnsOptions = choices(
    "yandex" to UiText.get(R.string.ui_yandeks),
    "cloudflare" to "Cloudflare",
    "google" to "Google",
    "doh-yandex" to UiText.get(R.string.ui_doh_yandeks),
    "doh-cloudflare" to "DoH Cloudflare",
    "doh-google" to "DoH Google",
    "operator" to UiText.get(R.string.ui_dns_operatora),
)

private val backendTypes = choices(
    "socks" to "SOCKS5",
    "ssh" to "SSH",
    "shadowsocks" to "Shadowsocks",
)

private val recordTypes = choices(
    "txt" to "TXT",
    "cname" to "CNAME",
    "a" to "A",
    "aaaa" to "AAAA",
    "mx" to "MX",
    "ns" to "NS",
    "srv" to "SRV",
    "null" to "NULL",
    "caa" to "CAA",
)

private val encryptionOptions = listOf(
    "0" to UiText.get(R.string.ui_net_d0cd22),
    "1" to "XOR",
    "2" to "ChaCha20",
    "3" to "AES-128-GCM",
    "4" to "AES-192-GCM",
    "5" to "AES-256-GCM",
)

private val openFluxKinds = listOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")

private val openFluxTransportChoices = choices(
    "yandex" to UiText.get(R.string.ui_yandeks),
    "volga" to "Volga",
    "max" to "MAX",
    "boards" to UiText.get(R.string.ui_doski),
    "mailru" to "Mail.ru",
    "mts" to "MTS Link",
    "telemost" to UiText.get(R.string.ui_telemost),
    "cupsonline" to "Cupsonline",
    "avito" to "Avito",
    "yandex_multistream" to UiText.get(R.string.ui_yandeks_neskolko_dokumentov),
)

private val olcrtcProviders = choices(
    "jitsi" to "Jitsi",
    "telemost" to UiText.get(R.string.ui_telemost),
    "wbstream" to "WBStream",
    "vkcalls" to "VK Calls",
    "vkteams" to "VK Teams",
    "mtslink" to "MTS Link",
    "dion" to "DION",
    "salutejazz" to "SaluteJazz",
    "max" to "MAX",
    "ktalk" to "Kontur Talk",
)

private val olcrtcTransports = choices(
    "datachannel" to "DataChannel",
    "vp8channel" to "VP8",
    "seichannel" to "SEI",
    "videochannel" to UiText.get(R.string.ui_video),
)

private val aivpnMasks = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski),
    "webrtc_zoom_v3" to "WebRTC Zoom v3",
    "quic_https_v2" to "QUIC HTTPS v2",
    "webrtc_yandex_telemost_v1" to UiText.get(R.string.ui_webrtc_yandeks_telemost_v1),
    "webrtc_vk_teams_v1" to "WebRTC VK Teams v1",
    "webrtc_sberjazz_v1" to UiText.get(R.string.ui_webrtc_sber_jazz_v1),
    "telegram_calls_v1" to "Telegram Calls v1",
    "whatsapp_voip_v1" to "WhatsApp VoIP v1",
    "vk_video_v1" to UiText.get(R.string.ui_vk_video_v1),
    "sber_salute_v1" to UiText.get(R.string.ui_sber_salute_v1),
    "avito_api_v1" to "Avito API v1",
)

private val freeturnProviders = choices(
    "vk" to UiText.get(R.string.ui_cherez_turn_zvonka_vk),
    "direct" to UiText.get(R.string.ui_napryamuyu_k_serveru),
)

private val freeturnObf = choices(
    "none" to UiText.get(R.string.ui_vyklyuchena),
    "rtpopus" to "RTP Opus",
    "rtpopus2" to "RTP Opus 2",
    "rtpopus3" to "RTP Opus 3",
)

private val dnsModeOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski),
    "plain" to "UDP/53",
    "doh" to "DNS-over-HTTPS",
)

private val engineOptions = choices(
    "qwdtt" to "qWDTT",
    "wdttplus" to "TARVIS (WDTT Plus)",
)

private fun schemaTeams(cfg: JSONObject): Boolean {
    if (cfg.has("prefer_teams")) return cfg.optBoolean("prefer_teams", false)
    return cfg.optString("vk_auth") == "teams" ||
        cfg.optBoolean("teams", false) ||
        cfg.optString("provider") == "teams"
}

private val qwdttFields = listOf(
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

private val csqttFields = listOf(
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

private val wdttPlusFields = listOf(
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

private val mrttFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "46000"),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    choice(
        "provider", UiText.get(R.string.ui_provayder), UiText.get(R.string.ui_vhod_4c3fdc),
        options = choices(
            "vk" to UiText.get(R.string.ui_akkaunt_vk),
            "max" to UiText.get(R.string.ui_akkaunt_max),
            "teams" to UiText.get(R.string.ui_vk_teams_bez_akkaunta),
        ),
        default = "vk",
    ),
    boolField("use_server", UiText.get(R.string.ui_akkaunt_servera), UiText.get(R.string.ui_vhod_4c3fdc), hint = UiText.get(R.string.ui_ispolzovat_privyazku_servera_vmesto_svoego_akkau), default = true),
    slider("workers", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_kolichestvo_potokov_1_100)),
    choice(
        "turn_transport", UiText.get(R.string.ui_transport_turn), UiText.get(R.string.ui_transport),
        options = choices("udp" to "UDP", "tcp" to "TCP"), default = "udp",
    ),
    choice("srtp_mode", UiText.get(R.string.ui_rezhim_srtp), UiText.get(R.string.ui_transport), srtpOptions, "auto"),
    text("custom_turn_ips", UiText.get(R.string.ui_servery_turn), UiText.get(R.string.ui_transport)),
    number("client_port", UiText.get(R.string.ui_lokalnyy_port), UiText.get(R.string.ui_transport), min = 1, max = 65535, default = "9000"),
    text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
    secret("diag_key", UiText.get(R.string.ui_klyuch_diagnostiki), UiText.get(R.string.ui_dopolnitelno)),
    jsonField("server_access", UiText.get(R.string.ui_parametry_servera_json), UiText.get(R.string.ui_dopolnitelno)),
    jsonField("binding", UiText.get(R.string.ui_privyazka_servera_json), UiText.get(R.string.ui_dopolnitelno)),
)

private val freeturnFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    choice(
        "provider", UiText.get(R.string.ui_provayder), UiText.get(R.string.ui_vhod_4c3fdc),
        options = freeturnProviders, default = "vk",
    ),
    boolChoice(
        "prefer_teams", UiText.get(R.string.ui_vhod_4c3fdc), UiText.get(R.string.ui_vhod_4c3fdc), teamsOptions,
        visible = { it.optString("provider", "vk") != "direct" },
    ),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "56000"),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    multiline(
        "links", UiText.get(R.string.ui_ssylki_na_zvonki_vk), UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_po_odnoy_v_stroke_dlya_vk_teams_ne_nuzhny),
        placeholder = "https://vk.com/call/join/...",
        visible = { it.optString("provider", "vk") != "direct" && !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", UiText.get(R.string.ui_vhod_4c3fdc),
        hint = UiText.get(R.string.ui_token_privyazannogo_akkaunta_vk),
        visible = { it.optString("provider", "vk") != "direct" && !schemaTeams(it) },
    ),
    number("threads", UiText.get(R.string.ui_potoki), UiText.get(R.string.ui_potoki), hint = "0..256", default = "12", min = 0, max = 256),
    number("streams_per_cred", UiText.get(R.string.ui_potokov_na_uchetku), UiText.get(R.string.ui_potoki), default = "12", min = 0, max = 256),
    choice(
        "relay_transport", UiText.get(R.string.ui_transport_do_turn), UiText.get(R.string.ui_transport),
        options = choices("tcp" to "TCP/TLS", "udp" to "UDP"), default = "tcp",
    ),
    choice(
        "tunnel_mode", UiText.get(R.string.ui_rezhim_7bff28), UiText.get(R.string.ui_transport),
        options = choices(
            "udp" to UiText.get(R.string.ui_udp_vstroennyy_wireguard),
            "tcp" to UiText.get(R.string.ui_tcp_pervoe_zveno_tsepochki),
        ),
        default = "udp",
    ),
    boolField(
        "bond", UiText.get(R.string.ui_obedinyat_sessii_bond), UiText.get(R.string.ui_transport),
        visible = { it.optString("tunnel_mode", "udp") == "tcp" },
    ),
    choice("obf_profile", UiText.get(R.string.ui_obfuskatsiya), UiText.get(R.string.ui_transport), freeturnObf, "none"),
    secret(
        "obf_key", UiText.get(R.string.ui_klyuch_obfuskatsii_64_hex), UiText.get(R.string.ui_transport),
        visible = { it.optString("obf_profile", "none") != "none" },
    ),
    number(
        "obf_timing", UiText.get(R.string.ui_zaderzhka_obfuskatsii_ms), UiText.get(R.string.ui_transport),
        default = "0", min = 0, visible = { it.optString("obf_profile", "none") != "none" },
    ),
    text("client_id", "Client ID", UiText.get(R.string.ui_transport)),
    choice("dns_mode", UiText.get(R.string.ui_dns_klienta), UiText.get(R.string.ui_transport), dnsModeOptions, "auto"),
    text("dns_servers", UiText.get(R.string.ui_dns_servery_klienta), UiText.get(R.string.ui_transport)),
    boolField("manual_captcha", UiText.get(R.string.ui_ruchnaya_kapcha), UiText.get(R.string.ui_transport)),
    text("turn_host", UiText.get(R.string.ui_turn_server_neobyazatelno), UiText.get(R.string.ui_transport)),
    multiline(
        "wg_config", UiText.get(R.string.ui_konfiguratsiya_wireguard_ili_amneziawg), UiText.get(R.string.ui_protokol),
        hint = UiText.get(R.string.ui_pusto_svoy_profil_v_tsepochke),
    ),
    jsonField("kcp", "KCP (JSON)", UiText.get(R.string.ui_dopolnitelno), visible = { it.optString("tunnel_mode", "udp") == "tcp" }),
)

private val openFluxFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    secret("secret", UiText.get(R.string.ui_sekret), UiText.get(R.string.ui_protokol), hint = UiText.get(R.string.ui_minimum_16_simvolov_esli_zadan)),
    boolField("negotiate", UiText.get(R.string.ui_soglasovanie_transporta), UiText.get(R.string.ui_protokol)),
    text("context", UiText.get(R.string.ui_kontekst), UiText.get(R.string.ui_protokol)),
    multiline("transport_yandex", UiText.get(R.string.ui_yandeks_url), UiText.get(R.string.ui_transporty)),
    multiline("transport_vyandex", "VYandex: URL", UiText.get(R.string.ui_transporty)),
    multiline("transport_boards", UiText.get(R.string.ui_doski_url), UiText.get(R.string.ui_transporty)),
    multiline("transport_mailru", "Mail.ru: URL", UiText.get(R.string.ui_transporty)),
    multiline("transport_cupsonline", "Cupsonline: URL", UiText.get(R.string.ui_transporty)),
    multiline("transport_avito", "Avito: URL", UiText.get(R.string.ui_transporty)),
    multiline("transport_telemost", UiText.get(R.string.ui_telemost_url), UiText.get(R.string.ui_transporty)),
    multiline("transport_direct", UiText.get(R.string.ui_direct_adres), UiText.get(R.string.ui_transporty), placeholder = "host:port"),
)

private val openFluxKeyFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    choice("transport", UiText.get(R.string.ui_transport), UiText.get(R.string.ui_protokol), openFluxTransportChoices, "yandex"),
    multiline(
        "doc_url", UiText.get(R.string.ui_ssylka_na_dokument_ili_dosku), UiText.get(R.string.ui_dokument),
        visible = { it.optString("transport", "yandex") != "max" && it.optString("transport", "yandex") != "yandex_multistream" },
    ),
    multiline(
        "doc_urls", UiText.get(R.string.ui_ssylki_na_dokumenty_po_odnoy_v_stroke), UiText.get(R.string.ui_dokument),
        hint = UiText.get(R.string.ui_minimum_dve_ssylki_na_dokumenty_ili_doski),
        array = true,
        visible = { it.optString("transport", "yandex") == "yandex_multistream" },
    ),
    secret(
        "max_token", UiText.get(R.string.ui_token_akkaunta_max), "MAX",
        visible = { it.optString("transport", "yandex") == "max" },
    ),
    number(
        "max_uid", UiText.get(R.string.ui_id_sobesednika_max), "MAX", default = "0",
        visible = { it.optString("transport", "yandex") == "max" },
    ),
    text("control_url", "Control URL", UiText.get(R.string.ui_protokol)),
    secret("key_token", UiText.get(R.string.ui_klyuch_podklyucheniya), UiText.get(R.string.ui_protokol)),
    boolField("e2e_encryption", UiText.get(R.string.ui_skvoznoe_shifrovanie_klyuchom), UiText.get(R.string.ui_protokol)),
)

private val olcrtcFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    choice("provider", UiText.get(R.string.ui_provayder), UiText.get(R.string.ui_protokol), olcrtcProviders, "jitsi"),
    choice("transport", UiText.get(R.string.ui_transport), UiText.get(R.string.ui_protokol), olcrtcTransports, "datachannel"),
    text("room", UiText.get(R.string.ui_komnata_ssylka), UiText.get(R.string.ui_protokol)),
    secret("key", UiText.get(R.string.ui_klyuch_64_hex), UiText.get(R.string.ui_protokol)),
    secret("token", UiText.get(R.string.ui_token_servisa), UiText.get(R.string.ui_protokol)),
    text("channel", UiText.get(R.string.ui_kanal_komnaty), UiText.get(R.string.ui_protokol)),
    text("dns", "DNS", UiText.get(R.string.ui_protokol), placeholder = "8.8.8.8:53"),
    text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_protokol)),
    number("options.vp8-fps", UiText.get(R.string.ui_vp8_kadrov_s), "VP8", default = "30", min = 1, max = 120, visible = { it.optString("transport") == "vp8channel" }),
    number("options.vp8-batch", UiText.get(R.string.ui_vp8_kadrov_v_pakete), "VP8", default = "64", min = 1, max = 64, visible = { it.optString("transport") == "vp8channel" }),
    number("options.fps", UiText.get(R.string.ui_sei_kadrov_s), "SEI", default = "30", min = 1, max = 120, visible = { it.optString("transport") == "seichannel" }),
    number("options.batch", UiText.get(R.string.ui_sei_kadrov_v_pakete), "SEI", default = "64", min = 1, max = 64, visible = { it.optString("transport") == "seichannel" }),
    number("options.frag", UiText.get(R.string.ui_sei_razmer_segmenta), "SEI", default = "900", min = 1, max = 65535, visible = { it.optString("transport") == "seichannel" }),
    number("options.ack-ms", UiText.get(R.string.ui_sei_ozhidanie_ack_ms), "SEI", default = "2000", min = 1, max = 60000, visible = { it.optString("transport") == "seichannel" }),
    choice(
        "options.video-codec", UiText.get(R.string.ui_kodek_video), UiText.get(R.string.ui_video),
        options = choices("qrcode" to "QR", "tile" to "Tile"), default = "qrcode",
        visible = { it.optString("transport") == "videochannel" },
    ),
    number("options.video-w", UiText.get(R.string.ui_video_shirina), UiText.get(R.string.ui_video), default = "1920", min = 1, max = 4096, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-h", UiText.get(R.string.ui_video_vysota), UiText.get(R.string.ui_video), default = "1080", min = 1, max = 4096, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-fps", UiText.get(R.string.ui_video_kadrov_s), UiText.get(R.string.ui_video), default = "30", min = 1, max = 120, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-qr-size", UiText.get(R.string.ui_qr_razmer_segmenta_0_avto), UiText.get(R.string.ui_video), default = "0", min = 0, max = 65535, visible = { it.optString("transport") == "videochannel" }),
    choice(
        "options.video-qr-recovery", UiText.get(R.string.ui_vosstanovlenie_qr), UiText.get(R.string.ui_video),
        options = choices(
            "low" to UiText.get(R.string.ui_nizkoe),
            "medium" to UiText.get(R.string.ui_srednee_03a4fe),
            "high" to UiText.get(R.string.ui_vysokoe),
            "highest" to UiText.get(R.string.ui_maksimalnoe),
        ),
        default = "low", visible = { it.optString("transport") == "videochannel" },
    ),
    number(
        "options.video-tile-module", UiText.get(R.string.ui_tile_razmer_modulya), UiText.get(R.string.ui_video),
        default = "4", min = 1, max = 270,
        visible = { it.optString("transport") == "videochannel" && stringAt(it, "options.video-codec", "qrcode") == "tile" },
    ),
    number(
        "options.video-tile-rs", UiText.get(R.string.ui_tile_vosstanovlenie), UiText.get(R.string.ui_video),
        default = "0", min = 0, max = 200,
        visible = { it.optString("transport") == "videochannel" && stringAt(it, "options.video-codec", "qrcode") == "tile" },
    ),
)

private fun dnsBackendFields(typeProvider: () -> String) = listOf(
    choice(
        "backend.type", UiText.get(R.string.ui_servis_na_servere), UiText.get(R.string.ui_servernoe_podklyuchenie),
        options = backendTypes, default = "socks",
        visible = { typeProvider() !in setOf("masterdns", "cottendns", "soar") },
    ),
    text("backend.user", UiText.get(R.string.ui_login), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh") }),
    secret("backend.password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh", "shadowsocks") }),
    multiline("backend.pk", UiText.get(R.string.ui_privatnyy_klyuch_ssh), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") == "ssh" }),
    choice(
        "backend.method", UiText.get(R.string.ui_metod_shifrovaniya), UiText.get(R.string.ui_servernoe_podklyuchenie),
        options = choices(
            "chacha20-ietf-poly1305" to "ChaCha20-IETF-Poly1305",
            "aes-256-gcm" to "AES-256-GCM",
            "aes-128-gcm" to "AES-128-GCM",
        ),
        default = "chacha20-ietf-poly1305",
        visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type") == "shadowsocks" },
    ),
)

private val masterDnsFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
    multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", array = true),
    choice(
        "options.RESOLVER_BALANCING_STRATEGY", UiText.get(R.string.ui_vybor_rezolverov), "DNS",
        options = choices(
            "" to UiText.get(R.string.ui_po_umolchaniyu), "1" to UiText.get(R.string.ui_sluchayno), "2" to UiText.get(R.string.ui_po_krugu),
            "3" to UiText.get(R.string.ui_menshe_poter), "4" to UiText.get(R.string.ui_menshe_zaderzhka), "5" to UiText.get(R.string.ui_gibridnaya_otsenka),
            "6" to UiText.get(R.string.ui_poteri_zatem_zaderzhka), "7" to UiText.get(R.string.ui_luchshie_po_poteryam_sluchayno),
            "8" to UiText.get(R.string.ui_luchshie_po_poteryam_po_krugu),
        ),
        default = "",
    ),
    number("options.PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_paketov_1_10), "DNS", min = 0, max = 10),
    number("options.SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_paketov_ustanovki_potoka), "DNS", min = 0, max = 10),
    choice(
        "options.UPLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_otpravki), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.DOWNLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_priema), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.BASE_ENCODE_DATA", UiText.get(R.string.ui_base_kodirovanie_dannyh), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "true" to UiText.get(R.string.ui_vklyucheno_6b961a), "false" to UiText.get(R.string.ui_vyklyucheno_0c527b)),
        default = "",
    ),
    number("options.MIN_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_minimum), "DNS", min = 0),
    number("options.MAX_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_maksimum), "DNS", min = 0),
    number("options.MIN_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_minimum), "DNS", min = 0),
    number("options.MAX_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_maksimum), "DNS", min = 0),
    jsonField("options", UiText.get(R.string.ui_drugie_parametry_masterdns_json), UiText.get(R.string.ui_dopolnitelno)),
)

private fun cottenOf(cfg: JSONObject): JSONObject = cfg.optJSONObject("cotten") ?: JSONObject()

private fun cottenMaxOf(cfg: JSONObject): JSONObject =
    cottenOf(cfg).optJSONObject("cottenMaxOptions") ?: JSONObject()

private fun cottenMaxVisible(cfg: JSONObject): Boolean {
    val c = cottenOf(cfg)
    return c.optString("tunnelMode", "legacy").trim().equals("cottenmax", ignoreCase = true) &&
        !c.optString("configPreset", "default").trim().equals("master-storm", ignoreCase = true)
}

private fun encryptedResolverVisible(cfg: JSONObject): Boolean =
    cottenOf(cfg).optString("transportMode", "preset").trim().lowercase() in setOf("dot", "doh", "doh3", "doq")

private val compressionChoices = choices(
    "" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB",
)

private fun engineTuningFields(includeMtuWeighted: Boolean): List<NativeField> {
    val strategies = mutableListOf("" to UiText.get(R.string.ui_po_umolchaniyu), "1" to UiText.get(R.string.ui_sluchayno), "2" to UiText.get(R.string.ui_po_krugu), "3" to UiText.get(R.string.ui_menshe_poter), "4" to UiText.get(R.string.ui_menshe_zaderzhka))
    if (includeMtuWeighted) strategies += "5" to UiText.get(R.string.ui_mtu_vzveshennyy)
    return listOf(
        choice("options.RESOLVER_BALANCING_STRATEGY", UiText.get(R.string.ui_vybor_rezolverov), UiText.get(R.string.ui_tyuning), strategies.toList(), ""),
        number("options.UPLOAD_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_otpravki_1_30), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.DOWNLOAD_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_priema_1_30), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.UPLOAD_SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_ustanovki_otpravki), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.DOWNLOAD_SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_ustanovki_priema), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        choice("options.UPLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_otpravki), UiText.get(R.string.ui_tyuning), compressionChoices, ""),
        choice("options.DOWNLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_priema), UiText.get(R.string.ui_tyuning), compressionChoices, ""),
        choice("options.BASE_ENCODE_DATA", UiText.get(R.string.ui_base_kodirovanie_dannyh), UiText.get(R.string.ui_tyuning), choices("" to UiText.get(R.string.ui_po_umolchaniyu), "true" to UiText.get(R.string.ui_vklyucheno_6b961a), "false" to UiText.get(R.string.ui_vyklyucheno_0c527b)), ""),
        number("options.MIN_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_minimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MAX_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_maksimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MIN_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_minimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MAX_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_maksimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        jsonField("options", UiText.get(R.string.ui_drugie_parametry_dvizhka_json), UiText.get(R.string.ui_dopolnitelno)),
    )
}

private val cottendnsBaseFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
    choice(
        "cotten.configPreset", UiText.get(R.string.ui_preset_cottendns), "CottenDNS",
        options = choices(
            "default" to UiText.get(R.string.ui_obychnyy),
            "speed" to UiText.get(R.string.ui_skorost),
            "survival" to UiText.get(R.string.ui_vyzhivanie),
            "tcp-survival" to UiText.get(R.string.ui_tcp_vyzhivanie),
            "master-storm" to UiText.get(R.string.ui_master_storm_sovmestimost),
        ),
        default = "default",
    ),
    choice(
        "cotten.tunnelMode", UiText.get(R.string.ui_rezhim_soedineniya), "CottenDNS",
        options = choices("legacy" to UiText.get(R.string.ui_klassicheskiy), "cottenmax" to "CottenMax"),
        default = "legacy",
    ),
    choice(
        "cotten.transportMode", UiText.get(R.string.ui_transport_rezolverov), "CottenDNS",
        options = choices(
            "preset" to UiText.get(R.string.ui_iz_preseta), "auto" to UiText.get(R.string.ui_avto_udp_zatem_tcp), "udp" to "UDP/53",
            "tcp" to "TCP/53", "dot" to "DoT", "doh" to "DoH", "doh3" to "DoH3", "doq" to "DoQ",
        ),
        default = "preset",
    ),
    choice(
        "cotten.deliveryMode", UiText.get(R.string.ui_tipy_dns_zapisey), "CottenDNS",
        options = choices(
            "preset" to UiText.get(R.string.ui_iz_preseta), "txt" to "TXT", "txt-cname" to "TXT + CNAME",
            "txt-https" to "TXT + HTTPS", "txt-aaaa" to "TXT + AAAA", "all" to UiText.get(R.string.ui_vse),
        ),
        default = "preset",
    ),
    choice(
        "cotten.qnameMode", UiText.get(R.string.ui_forma_imeni_zaprosa), "CottenDNS",
        options = choices("preset" to UiText.get(R.string.ui_iz_preseta), "off" to UiText.get(R.string.ui_klassicheskaya_63), "moderate" to UiText.get(R.string.ui_srednyaya_42), "aggressive" to UiText.get(R.string.ui_korotkaya_32)),
        default = "preset",
    ),
    choice(
        "cotten.ipMode", UiText.get(R.string.ui_semeystvo_adresov_rezolverov), "CottenDNS",
        options = choices("preset" to UiText.get(R.string.ui_avto), "auto" to UiText.get(R.string.ui_ipv4_s_rezervom_ipv6), "dual" to "IPv4 + IPv6", "ipv4" to UiText.get(R.string.ui_tolko_ipv4), "ipv6" to UiText.get(R.string.ui_tolko_ipv6)),
        default = "preset",
    ),
    choice(
        "cotten.queryRateLimit", UiText.get(R.string.ui_limit_dns_zaprosov_zaprosov_s), "CottenDNS",
        options = choices("off" to UiText.get(R.string.ui_vyklyuchen), "2" to "2", "3" to "3", "5" to "5", "8" to "8", "10" to "10"),
        default = "off",
    ),
    choice(
        "cotten.queryRateScope", UiText.get(R.string.ui_oblast_limita_zaprosov), "CottenDNS",
        options = choices("total" to UiText.get(R.string.ui_vse_zaprosy), "resolver" to UiText.get(R.string.ui_na_rezolver), "domain" to UiText.get(R.string.ui_na_domen)),
        default = "total",
    ),
    choice(
        "cotten.timingMask", UiText.get(R.string.ui_nastroyka_taymingov), "CottenDNS",
        options = choices("off" to UiText.get(R.string.ui_vyklyuchena), "light" to UiText.get(R.string.ui_legkaya), "strong" to UiText.get(R.string.ui_silnaya)),
        default = "off",
    ),
    number("cotten.backgroundScanParallelism", UiText.get(R.string.ui_fonovyy_skan_rezolverov), "CottenDNS", min = 1, max = 100, default = "1"),
    text("cotten.resolverTlsServerName", UiText.get(R.string.ui_tls_imya_rezolvera_sni), "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverTlsPin", "TLS pin (base64 SHA-256)", "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoTPort", UiText.get(R.string.ui_port_dot_doq), "CottenDNS", default = "853", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPort", UiText.get(R.string.ui_port_doh), "CottenDNS", default = "443", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPath", UiText.get(R.string.ui_put_doh), "CottenDNS", default = "/dns-query", visible = ::encryptedResolverVisible),
)

private val cottenMaxFields = listOf(
    choice(
        "cotten.cottenMaxOptions.trafficProfile", UiText.get(R.string.ui_profil_trafika), "CottenMax",
        options = choices("full" to UiText.get(R.string.ui_full_polnyy), "low" to UiText.get(R.string.ui_low_ekonomnyy)),
        default = "full", visible = ::cottenMaxVisible,
    ),
    number("cotten.cottenMaxOptions.lowReductionPercent", UiText.get(R.string.ui_snizhenie_trafika_low), "CottenMax", min = 10, max = 90, default = "35", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.standbyDomains", UiText.get(R.string.ui_rezervnye_domeny_cherez_zapyatuyu), "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.failoverAfterMs", UiText.get(R.string.ui_pereklyuchenie_domena_ms), "CottenMax", min = 100, max = 60000, default = "3000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.safeQName", UiText.get(R.string.ui_bezopasnaya_dlina_qname), "CottenMax", min = 64, max = 253, default = "101", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxQName", UiText.get(R.string.ui_maksimalnaya_dlina_qname), "CottenMax", min = 64, max = 253, default = "253", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxAnswer", UiText.get(R.string.ui_maksimalnyy_otvet_dns_bayt), "CottenMax", min = 512, max = 1232, default = "1232", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxPathWindow", UiText.get(R.string.ui_okno_na_put_rezolvera), "CottenMax", min = 1, max = 1024, default = "256", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxInflight", UiText.get(R.string.ui_zaprosov_v_polete), "CottenMax", min = 1, max = 4096, default = "256", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.fecDownloadEnabled", UiText.get(R.string.ui_fec_na_priem), "CottenMax", default = false, visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecDataShards", "FEC: data shards", "CottenMax", min = 2, max = 16, default = "4", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecParityShards", "FEC: parity shards", "CottenMax", min = 1, max = 4, default = "1", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.sessionIdleMs", UiText.get(R.string.ui_taym_aut_prostoya_sessii_ms), "CottenMax", min = 1000, max = 90000, default = "90000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.holdMs", UiText.get(R.string.ui_uderzhanie_oprosa_ms), "CottenMax", min = 0, max = 1500, default = "500", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryEnabled", UiText.get(R.string.ui_avtopoisk_rezolverov), "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCountry", UiText.get(R.string.ui_strana_avtopoiska_ir_ili_pusto), "CottenMax", placeholder = "IR", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoverySampleRanges", UiText.get(R.string.ui_primerov_diapazonov), "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryCacheEnabled", UiText.get(R.string.ui_kesh_avtopoiska), "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryNetworkId", UiText.get(R.string.ui_id_seti_dlya_kesha), "CottenMax", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCandidates", UiText.get(R.string.ui_kandidaty_avtopoiska_cherez_zapyatuyu), "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryWant", UiText.get(R.string.ui_tsel_avtopoiska_rezolverov), "CottenMax", min = 1, max = 4096, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryConcurrency", UiText.get(R.string.ui_parallelnost_avtopoiska), "CottenMax", min = 1, max = 64, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryPaceMs", UiText.get(R.string.ui_pauza_avtopoiska_ms), "CottenMax", min = 1, max = 60000, default = "20", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.dnsPaddingBlockSize", UiText.get(R.string.ui_razmer_dns_paddinga), "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.labelCountJitter", UiText.get(R.string.ui_sluchaynoe_chislo_metok), "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.qnameLossGuard", UiText.get(R.string.ui_zaschita_qname_ot_poter), "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.doh3FallbackToDoh", UiText.get(R.string.ui_doh3_s_otkatom_na_doh), "CottenMax", default = false, visible = ::cottenMaxVisible),
)

private val cottendnsFields = cottendnsBaseFields + cottenMaxFields + engineTuningFields(includeMtuWeighted = true)

private val stormDnsFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
) + engineTuningFields(includeMtuWeighted = false) + listOf(
    multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", hint = UiText.get(R.string.ui_po_odnomu_v_stroke_pusto_sistemnye), array = true),
)

private fun dnsFieldsFor(protocol: String): List<NativeField> {
    val base = mutableListOf<NativeField>()
    base += text("name", UiText.get(R.string.ui_nazvanie_profilya))
    base += text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol))
    if (protocol == "dnstt" || protocol == "vaydns") {
        base += text("pubkey", UiText.get(R.string.ui_publichnyy_klyuch_servera), UiText.get(R.string.ui_protokol), placeholder = UiText.get(R.string.ui_64_hex_simvola))
    }
    if (protocol == "slipstream") {
        base += multiline("cert", UiText.get(R.string.ui_sertifikat_servera_pem), UiText.get(R.string.ui_protokol))
        base += boolField("authoritative", UiText.get(R.string.ui_rezolver_avtoritetnyy_server), UiText.get(R.string.ui_protokol))
        base += choice(
            "congestion_control", UiText.get(R.string.ui_upravlenie_peregruzkoy), UiText.get(R.string.ui_protokol),
            options = choices("bbr" to "BBR", "dcubic" to "DCUBIC"), default = "bbr",
        )
        base += number("keep_alive_interval", UiText.get(R.string.ui_keepalive_quic_ms), UiText.get(R.string.ui_protokol), min = 0)
    }
    if (protocol == "vaydns") {
        base += choice("record_type", UiText.get(R.string.ui_tip_dns_zapisi), UiText.get(R.string.ui_protokol), recordTypes, "txt")
        base += boolField("dnstt_compat", UiText.get(R.string.ui_sovmestimost_s_dnstt), UiText.get(R.string.ui_protokol))
        base += number("clientid_size", UiText.get(R.string.ui_razmer_clientid_bayt), UiText.get(R.string.ui_protokol), default = "2", min = 0)
        base += text("idle_timeout", UiText.get(R.string.ui_taym_aut_prostoya), UiText.get(R.string.ui_protokol))
        base += text("keepalive", UiText.get(R.string.ui_interval_keepalive), UiText.get(R.string.ui_protokol))
    }
    if (protocol == "soar") {
        base += text("pubkey", UiText.get(R.string.ui_publichnyy_klyuch_servera), UiText.get(R.string.ui_protokol), placeholder = "base64 Ed25519")
        base += choice(
            "soar.transport", UiText.get(R.string.ui_transport_dns_rezolvera), "Soar",
            options = choices(
                "auto" to UiText.get(R.string.ui_avto_udp_s_perehodom_na_tcp),
                "on" to UiText.get(R.string.ui_udp_i_tcp_vmeste),
                "only" to UiText.get(R.string.ui_tolko_tcp),
                "off" to UiText.get(R.string.ui_tolko_udp),
            ),
            default = "auto",
        )
        base += boolField("soar.discovery", UiText.get(R.string.ui_iskat_rabochie_rezolvery), "Soar", default = true)
        base += text("soar.country", UiText.get(R.string.ui_strana_seti_ir_ili_pusto), "Soar", placeholder = "IR", default = "IR")
        base += number("soar.discoveryWant", UiText.get(R.string.ui_tselevyh_zhivyh_rezolverov), "Soar", default = "2", min = 1, max = 32)
        base += number("soar.discoveryConcurrency", UiText.get(R.string.ui_parallelnost_poiska), "Soar", default = "2", min = 1, max = 16)
        base += number("soar.discoveryPaceMs", UiText.get(R.string.ui_pauza_mezhdu_popytkami_ms), "Soar", default = "1000", min = 100, max = 5000)
        base += number("soar.maxInflight", UiText.get(R.string.ui_zaprosov_v_polete_vsego), "Soar", default = "128", min = 8, max = 1024)
        base += number("soar.maxPathWindow", UiText.get(R.string.ui_okno_na_put_rezolvera), "Soar", default = "32", min = 2, max = 128)
        base += number("soar.maxAnswer", UiText.get(R.string.ui_maksimalnyy_otvet_dns_bayt), "Soar", default = "1232", min = 512, max = 1232)
        base += number("soar.maxQName", UiText.get(R.string.ui_maksimalnaya_dlina_imeni_zaprosa), "Soar", default = "253", min = 101, max = 253)
        base += number("soar.safeQName", UiText.get(R.string.ui_nachalnaya_bezopasnaya_dlina_imeni), "Soar", default = "101", min = 101, max = 253)
        base += number("soar.holdMs", UiText.get(R.string.ui_uderzhanie_oprosa_ms), "Soar", default = "500", min = 100, max = 1500)
        base += number("soar.maxStreams", UiText.get(R.string.ui_maksimum_tcp_potokov), "Soar", default = "128", min = 8, max = 256)
        base += number("soar.streamWindowKiB", UiText.get(R.string.ui_okno_priema_potoka_kib), "Soar", default = "256", min = 64, max = 1024)
        base += number("soar.sendBufferKiB", UiText.get(R.string.ui_bufer_otpravki_potoka_kib), "Soar", default = "64", min = 32, max = 1024)
        base += number("soar.sessionIdleSeconds", UiText.get(R.string.ui_taym_aut_prostoya_sessii_s), "Soar", default = "90", min = 15, max = 110)
        base += number("soar.dialTimeoutSeconds", UiText.get(R.string.ui_taym_aut_podklyucheniya_s), "Soar", default = "90", min = 5, max = 120)
    }
    base += multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", hint = UiText.get(R.string.ui_po_odnomu_v_stroke_pusto_sistemnye), array = true)
    if (protocol !in setOf("masterdns", "cottendns", "soar")) {
        base += dnsBackendFields { protocol }
    }
    return base
}

private val s3Fields = listOf(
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

private val aivpnFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("key", UiText.get(R.string.ui_klyuch_podklyucheniya), UiText.get(R.string.ui_protokol)),
    choice("mask", UiText.get(R.string.ui_profil_trafika), UiText.get(R.string.ui_protokol), aivpnMasks, "auto"),
    boolField("polymorphic", UiText.get(R.string.ui_polimorfnyy_profil_na_osnove_vybrannogo), UiText.get(R.string.ui_protokol)),
    number("adaptive_level", UiText.get(R.string.ui_uroven_adaptatsii), UiText.get(R.string.ui_protokol), default = "0", min = 0, max = 3),
    text("dns", UiText.get(R.string.ui_dns_cherez_zapyatuyu_90f1c4), UiText.get(R.string.ui_protokol), placeholder = "1.1.1.1,8.8.8.8"),
)

private val sstpFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
    number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "443"),
    text("username", UiText.get(R.string.ui_imya_polzovatelya), UiText.get(R.string.ui_server)),
    secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
    text("sni", "SNI (Server Name)", UiText.get(R.string.ui_protokol)),
    boolField("allow_insecure", UiText.get(R.string.ui_razreshit_nedoverennyy_sertifikat), UiText.get(R.string.ui_protokol)),
    boolField("use_server_dns", UiText.get(R.string.ui_ispolzovat_dns_servera), UiText.get(R.string.ui_protokol)),
)

private val totsProviders = choices(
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

private val totsFields = listOf(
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

private val joreyFields = listOf(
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

object NativeSchema {
    fun protocolKey(profile: Profile): String {
        val raw = profile.protocol.lowercase()
        if (raw == "slipnet") {
            val type = runCatching { JSONObject(profile.carrierConfig).optString("type").lowercase() }.getOrDefault("")
            return type.ifBlank { "dnstt" }
        }
        return when (raw) {
            "wdttplus", "wdtt-plus", "wdtt" -> "wdttplus"
            else -> raw
        }
    }

    fun fieldsFor(profile: Profile): List<NativeField> = fieldsFor(protocolKey(profile))

    fun fieldsFor(protocol: String): List<NativeField> = when (protocol.lowercase()) {
        "qwdtt", "wdtt" -> qwdttFields
        "csqtt" -> csqttFields
        "wdttplus" -> wdttPlusFields
        "mrtt" -> mrttFields
        "freeturn" -> freeturnFields
        "openflux" -> openFluxFields
        "openfluxkey" -> openFluxKeyFields
        "olcrtc" -> olcrtcFields
        "masterdns" -> masterDnsFields
        "stormdns" -> stormDnsFields
        "cottendns" -> cottendnsFields
        "dnstt", "vaydns", "slipstream", "soar" -> dnsFieldsFor(protocol.lowercase())
        "s3bypass" -> s3Fields
        "aivpn" -> aivpnFields
        "sstp" -> sstpFields
        "tots" -> totsFields
        "jorey" -> joreyFields
        else -> listOf(
            text("name", UiText.get(R.string.ui_nazvanie_profilya)),
            text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
            number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "56000"),
            secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
            text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
        )
    }

    fun supportsTeams(profile: Profile): Boolean =
        protocolKey(profile) in setOf("qwdtt", "csqtt", "wdttplus", "freeturn") ||
            (protocolKey(profile) == "mrtt")

    fun isTeams(cfg: JSONObject): Boolean {
        if (cfg.has("prefer_teams")) return cfg.optBoolean("prefer_teams", false)
        return cfg.optString("vk_auth") == "teams" ||
            cfg.optBoolean("teams", false) ||
            cfg.optString("provider") == "teams"
    }

    fun initialConfig(profile: Profile): JSONObject {
        val cfg = parse(profile.carrierConfig)
        val protocol = protocolKey(profile)
        if (cfg.optString("type").isBlank()) cfg.put("type", protocol)
        if (cfg.optString("name").isBlank() && profile.name.isNotBlank()) cfg.put("name", profile.name)
        if (!cfg.has("prefer_teams")) {
            val teams = when (protocol) {
                "mrtt" -> cfg.optString("provider", profile.provider).lowercase() in setOf("teams", "vk-teams") ||
                    profile.provider.lowercase() in setOf("vk-teams", "teams")
                "freeturn" -> profile.preferTeams
                else -> profile.preferTeams
            }
            if (teams) cfg.put("prefer_teams", true)
        }
        when (protocol) {
            "qwdtt", "csqtt", "wdttplus", "mrtt", "freeturn" -> {
                fillText(cfg, "server", profile.server.host)
                fillText(cfg, "server_port", profile.server.port.toString())
                fillText(cfg, "password", profile.server.password)
                if (!cfg.has("workers")) cfg.put("workers", profile.workers)
            }
        }
        when (protocol) {
            "qwdtt", "wdtt", "wdttplus" -> {
                fillText(cfg, "mode", if (protocol == "qwdtt") "wg" else profile.mode)
                fillText(cfg, "raw_port", profile.server.rawPort.toString())
                if (!cfg.has("direct_port")) cfg.put("direct_port", 56002)
                fillHashes(cfg, profile.invite)
                if (!cfg.has("hash_source")) cfg.put("hash_source", "manual")
                if (!cfg.has("obfs")) cfg.put("obfs", if (profile.obfs == "rtp-srtp") "video" else "audio")
                if (!cfg.has("turn_transport") && cfg.has("turn_tcp")) {
                    cfg.put("turn_transport", if (cfg.optBoolean("turn_tcp", true)) "tcp" else "udp")
                }
                if (!cfg.has("turn_transport")) cfg.put("turn_transport", "tcp")
                if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
                if (!cfg.has("prefer_teams") && cfg.optString("vk_auth") == "teams") cfg.put("prefer_teams", true)
            }
            "csqtt" -> {
                fillHashes(cfg, profile.invite)
                if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
                val token = cfg.optString("vk_access_token")
                if (!cfg.has("hash_source")) cfg.put("hash_source", if (token.isNotBlank()) "auto_js" else "manual")
                if (!cfg.has("vk_anon_path")) cfg.put("vk_anon_path", if (token.isNotBlank()) "auto_js" else "vkcalls")
                if (!cfg.has("csqtt_version")) cfg.put("csqtt_version", "2.5.0")
                if (!cfg.has("turn_transport")) {
                    cfg.put("turn_transport", if (cfg.optBoolean("turn_tcp", false)) "tcp_tls" else "udp")
                }
                if (!cfg.has("srtp_mode")) cfg.put("srtp_mode", cfg.optString("native_srtp").ifBlank { "auto" })
                if (!cfg.has("obfs")) cfg.put("obfs", "unified")
                if (!cfg.has("fingerprint")) cfg.put("fingerprint", "firefox")
                if (!cfg.has("client_ids")) cfg.put("client_ids", "8202606,6287487")
            }
            "mrtt" -> {
                if (!cfg.has("provider")) {
                    val mapped = when (profile.provider.lowercase()) {
                        "max" -> "max"
                        "vk-teams", "teams" -> "teams"
                        else -> cfg.optString("provider", "vk")
                    }
                    cfg.put("provider", mapped)
                }
                if (!cfg.has("turn_transport")) cfg.put("turn_transport", "udp")
                if (!cfg.has("srtp_mode")) cfg.put("srtp_mode", cfg.optString("native_srtp").ifBlank { "auto" })
                if (!cfg.has("use_server")) cfg.put("use_server", true)
                if (!cfg.has("client_port")) cfg.put("client_port", 9000)
                if (!cfg.has("prefer_teams") && cfg.optString("provider") == "teams") cfg.put("prefer_teams", true)
            }
            "freeturn" -> {
                if (!cfg.has("provider")) {
                    cfg.put("provider", if (profile.provider == "manual" || profile.carrier == "direct") "direct" else "vk")
                }
                fillText(cfg, "links", profile.invite)
                if (!cfg.has("threads")) cfg.put("threads", 12)
                if (!cfg.has("streams_per_cred")) cfg.put("streams_per_cred", 12)
                if (!cfg.has("relay_transport")) cfg.put("relay_transport", "tcp")
                if (!cfg.has("tunnel_mode")) cfg.put("tunnel_mode", "udp")
                if (!cfg.has("obf_profile")) cfg.put("obf_profile", "none")
                if (!cfg.has("dns_mode")) cfg.put("dns_mode", "auto")
                if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
                if (cfg.optString("tunnel_mode") == "tcp") {
                    cfg.put("tunnel_mode", "tcp")
                }
                if (cfg.has("provider") && cfg.optString("provider") == "direct") cfg.put("prefer_teams", false)
            }
            "openflux" -> {
                val transports = cfg.optJSONArray("transports")
                if (transports != null) {
                    for (i in 0 until transports.length()) {
                        val item = transports.optJSONObject(i) ?: continue
                        val type = item.optString("type")
                        if (type !in openFluxKinds) continue
                        val value = if (type == "direct") item.optString("dial") else item.optString("url")
                        cfg.put("transport_$type", value)
                    }
                }
                if (!cfg.has("negotiate")) cfg.put("negotiate", false)
            }
            "openfluxkey" -> {
                if (!cfg.has("transport")) cfg.put("transport", "yandex")
            }
            "olcrtc" -> {
                if (!cfg.has("provider")) cfg.put("provider", profile.provider.ifBlank { "jitsi" })
                if (!cfg.has("transport")) cfg.put("transport", "datachannel")
                fillText(cfg, "room", profile.room.url.ifBlank { profile.jitsiRoom })
                fillText(cfg, "key", profile.server.password)
                if (!cfg.has("dns")) cfg.put("dns", "8.8.8.8:53")
                val options = cfg.optJSONObject("options")
                if (cfg.optString("transport") == "datachannel" && options != null) {
                    for (key in listOf("vp8-fps", "vp8-batch", "fps", "batch", "frag", "ack-ms",
                        "video-codec", "video-w", "video-h", "video-fps", "video-qr-size", "video-qr-recovery",
                        "video-tile-module", "video-tile-rs")) {
                        if (options.has(key) && cfg.optString("transport") != "videochannel") {
                            val keep = when (key) {
                                "vp8-fps", "vp8-batch" -> cfg.optString("transport") == "vp8channel"
                                "fps", "batch", "frag", "ack-ms" -> cfg.optString("transport") == "seichannel"
                                else -> false
                            }
                            if (!keep) options.remove(key)
                        }
                    }
                }
                if (!cfg.has("device_id") && profile.id.isNotBlank()) cfg.put("device_id", profile.id)
            }
            "dnstt", "vaydns", "slipstream", "soar", "masterdns", "stormdns", "cottendns" -> {
                fillText(cfg, "domain", profile.server.host)
                if (protocol == "soar" && !cfg.has("pubkey") && cfg.has("server_public_key")) {
                    cfg.put("pubkey", cfg.optString("server_public_key"))
                }
                if (!cfg.has("pubkey") && profile.server.password.isNotBlank() && protocol in setOf("dnstt", "vaydns", "soar")) {
                    cfg.put("pubkey", profile.server.password)
                }
                if (!cfg.has("mkey") && profile.server.password.isNotBlank() && protocol in setOf("masterdns", "cottendns", "stormdns")) {
                    cfg.put("mkey", profile.server.password)
                }
                if (!cfg.has("backend") && protocol in setOf("dnstt", "vaydns", "slipstream")) {
                    cfg.put("backend", JSONObject().put("type", "socks"))
                }
                if (cfg.optJSONObject("backend") != null) {
                    val backend = cfg.optJSONObject("backend")!!
                    if (!backend.has("type")) backend.put("type", "socks")
                }
                when (protocol) {
                    "vaydns" -> {
                        defaults(cfg, "record_type", "txt")
                        defaults(cfg, "dnstt_compat", false)
                        defaults(cfg, "clientid_size", 2)
                        defaults(cfg, "idle_timeout", "")
                        defaults(cfg, "keepalive", "")
                    }
                    "slipstream" -> {
                        defaults(cfg, "cert", "")
                        defaults(cfg, "authoritative", false)
                        defaults(cfg, "congestion_control", "bbr")
                        defaults(cfg, "keep_alive_interval", 400)
                    }
                    "masterdns", "cottendns", "stormdns" -> {
                        defaults(cfg, "encryption", 1)
                        if (protocol == "cottendns") normalizeCottenConfig(cfg)
                        if (protocol == "masterdns" || protocol == "stormdns") {
                            if (!cfg.has("options")) cfg.put("options", JSONObject())
                        }
                    }
                    "soar" -> {
                        cfg.put("domain", SoarConfig.normalizeZone(cfg.optString("domain")))
                        cfg.put("soar", SoarConfig.normalize(cfg.optJSONObject("soar")))
                    }
                }
            }
            "s3bypass" -> {
                if (!cfg.has("storage")) cfg.put("storage", JSONObject())
                val storage = cfg.optJSONObject("storage") ?: JSONObject().also { cfg.put("storage", it) }
                defaults(storage, "endpoint", "")
                defaults(storage, "region", "ru-central1")
                defaults(storage, "bucket", "")
                defaults(storage, "prefix", "framecraft")
                defaults(storage, "sessionsDir", "sessions")
                defaults(storage, "accessKey", "")
                defaults(storage, "secretKey", "")
                if (!cfg.has("tuning")) cfg.put("tuning", JSONObject())
                val tuning = cfg.optJSONObject("tuning") ?: JSONObject().also { cfg.put("tuning", it) }
                defaults(tuning, "pollIntervalMs", 100)
                defaults(tuning, "writeIntervalMs", 80)
                defaults(tuning, "idleTimeoutSec", 3600)
                defaults(tuning, "maxFileSizeBytes", 16777216)
            }
            "aivpn" -> {
                fillText(cfg, "key", profile.invite)
                defaults(cfg, "mask", "auto")
                defaults(cfg, "polymorphic", false)
                defaults(cfg, "adaptive_level", 0)
                defaults(cfg, "dns", "")
            }
            "sstp" -> {
                fillText(cfg, "server", profile.server.host)
                if (!cfg.has("server_port")) cfg.put("server_port", if (profile.server.port == 56000) 443 else profile.server.port)
                fillText(cfg, "username", profile.turnUser)
                fillText(cfg, "password", profile.server.password)
                defaults(cfg, "sni", "")
                defaults(cfg, "allow_insecure", false)
                defaults(cfg, "use_server_dns", false)
            }
            "tots" -> {
                val config = cfg.optJSONObject("config") ?: JSONObject().also { cfg.put("config", it) }
                defaults(config, "version", 1)
                fillText(config, "peer", profile.server.host)
                defaults(config, "webrtc_port", if (profile.server.port == 56000) 0 else profile.server.port)
                defaults(config, "turn_port", 0)
                fillText(config, "password", profile.server.password)
                fillText(config, "device_id", profile.id.takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess }.orEmpty())
                defaults(config, "provider", "vk")
                if (!config.has("provider_data")) config.put("provider_data", JSONObject())
                defaultValue(config, "mtu", profile.mtu.coerceIn(576, 1400))
                defaults(cfg, "workers", profile.workers.coerceIn(1, 256))
                defaults(cfg, "relay_only", false)
                defaults(cfg, "no_egress_pinning", false)
            }
            "jorey" -> {
                val config = cfg.optJSONObject("config") ?: JSONObject().also { cfg.put("config", it) }
                defaults(config, "version", 1)
                defaults(config, "wss", "")
                defaults(config, "https", "")
                defaults(config, "tlsName", "")
                defaults(config, "seed", "")
                defaults(config, "caPem", "")
                defaults(config, "psk", "")
            }
        }
        return cfg
    }

    private fun normalizeCottenConfig(cfg: JSONObject) {
        val cotten = cfg.optJSONObject("cotten") ?: JSONObject().also { cfg.put("cotten", it) }
        val preset = cotten.optString("configPreset", "default").trim().lowercase()
        cotten.put("configPreset", if (preset in setOf("default", "speed", "survival", "tcp-survival", "master-storm")) preset else "default")
        fun pick(obj: JSONObject, key: String, allowed: Set<String>, fallback: String) {
            val value = obj.optString(key).trim().lowercase()
            obj.put(key, if (value in allowed) value else fallback)
        }
        pick(cotten, "tunnelMode", setOf("legacy", "cottenmax"), "legacy")
        if (cotten.optString("configPreset") == "master-storm") cotten.put("tunnelMode", "legacy")
        pick(cotten, "transportMode", setOf("preset", "auto", "udp", "tcp", "dot", "doh", "doh3", "doq"), "preset")
        pick(cotten, "deliveryMode", setOf("preset", "txt", "txt-cname", "txt-https", "txt-aaaa", "all"), "preset")
        pick(cotten, "qnameMode", setOf("preset", "off", "moderate", "aggressive"), "preset")
        pick(cotten, "ipMode", setOf("preset", "auto", "dual", "ipv4", "ipv6"), "preset")
        pick(cotten, "queryRateLimit", setOf("off", "2", "3", "5", "8", "10"), "off")
        pick(cotten, "queryRateScope", setOf("total", "resolver", "domain"), "total")
        pick(cotten, "timingMask", setOf("off", "light", "strong"), "off")
        fun clamp(obj: JSONObject, key: String, min: Int, max: Int, fallback: Int) {
            obj.put(key, obj.optInt(key, fallback).coerceIn(min, max))
        }
        clamp(cotten, "backgroundScanParallelism", 1, 100, 1)
        defaults(cotten, "resolverTlsServerName", "")
        defaults(cotten, "resolverTlsPin", "")
        defaults(cotten, "resolverDoTPort", "853")
        defaults(cotten, "resolverDoHPort", "443")
        defaults(cotten, "resolverDoHPath", "/dns-query")
        val max = cotten.optJSONObject("cottenMaxOptions") ?: JSONObject().also { cotten.put("cottenMaxOptions", it) }
        pick(max, "trafficProfile", setOf("full", "low"), "full")
        defaults(max, "lowReductionPercent", 35)
        defaults(max, "standbyDomains", "")
        defaults(max, "failoverAfterMs", 3000)
        defaults(max, "safeQName", 101)
        defaults(max, "maxQName", 253)
        defaults(max, "maxAnswer", 1232)
        defaults(max, "maxPathWindow", 256)
        defaults(max, "maxInflight", 256)
        defaults(max, "fecDownloadEnabled", false)
        defaults(max, "fecDataShards", 4)
        defaults(max, "fecParityShards", 1)
        defaults(max, "sessionIdleMs", 90000)
        defaults(max, "holdMs", 500)
        defaults(max, "discoveryEnabled", false)
        defaults(max, "discoveryCountry", "")
        defaults(max, "discoverySampleRanges", 0)
        defaults(max, "discoveryCacheEnabled", false)
        defaults(max, "discoveryNetworkId", "")
        defaults(max, "discoveryCandidates", "")
        defaults(max, "discoveryWant", 16)
        defaults(max, "discoveryConcurrency", 16)
        defaults(max, "discoveryPaceMs", 20)
        defaults(max, "dnsPaddingBlockSize", 0)
        defaults(max, "labelCountJitter", false)
        defaults(max, "qnameLossGuard", false)
        defaults(max, "doh3FallbackToDoh", false)
        clamp(max, "lowReductionPercent", 10, 90, 35)
        clamp(max, "failoverAfterMs", 100, 60000, 3000)
        clamp(max, "safeQName", 64, 253, 101)
        clamp(max, "maxQName", 64, 253, 253)
        clamp(max, "maxAnswer", 512, 1232, 1232)
        clamp(max, "maxPathWindow", 1, 1024, 256)
        clamp(max, "maxInflight", 1, 4096, 256)
        clamp(max, "fecDataShards", 2, 16, 4)
        clamp(max, "fecParityShards", 1, 4, 1)
        clamp(max, "sessionIdleMs", 1000, 90000, 90000)
        clamp(max, "holdMs", 0, 1500, 500)
        clamp(max, "discoverySampleRanges", 0, 4096, 0)
        clamp(max, "discoveryWant", 1, 4096, 16)
        clamp(max, "discoveryConcurrency", 1, 64, 16)
        clamp(max, "discoveryPaceMs", 1, 60000, 20)
        clamp(max, "dnsPaddingBlockSize", 0, 4096, 0)
        val country = max.optString("discoveryCountry").trim().lowercase()
        max.put("discoveryCountry", if (country.matches(Regex("[a-z]{2}"))) country else "")
        val traffic = max.optString("trafficProfile").trim().lowercase()
        max.put("trafficProfile", if (traffic == "low") "low" else "full")
    }

    fun syncProfile(base: Profile, cfg: JSONObject, name: String, mtu: Int): Profile {
        val protocol = protocolKey(base)
        val out = JSONObject(cfg.toString())
        out.put("type", protocol)
        out.put("name", name.trim())
        if (protocol == "openfluxkey") out.put("mtu", mtu.coerceIn(576, 1500))
        if (protocol == "mrtt") {
            if (out.optString("provider") == "teams") out.put("prefer_teams", true) else out.remove("prefer_teams")
        } else if (protocol == "freeturn" && out.optString("provider") == "direct") {
            out.remove("prefer_teams")
        }
        val fields = fieldsFor(protocol)
        for (field in fields) {
            if (!field.visible(out)) continue
            val value = getString(out, field)
            if (field.kind == NativeFieldKind.CHOICE && field.booleanValue) {
                setString(out, field, value)
            }
        }
        val workersField = fields.firstOrNull { it.key == "workers" && it.kind == NativeFieldKind.SLIDER }
        val workers = if (workersField != null && out.has("workers")) {
            out.optInt("workers", base.workers).coerceAtLeast(1)
        } else {
            base.workers
        }
        var updated = base.copy(
            name = name.trim().ifBlank { nativeTitle(protocol) },
            mtu = mtu.coerceIn(576, 1500),
            workers = workers,
            carrierConfig = out.toString(),
        )
        val teams = isTeams(out)
        if (protocol in setOf("qwdtt", "csqtt", "wdttplus")) {
            val nextToken = if (teams) base.vkAccessToken else out.optString("vk_access_token")
            out.remove("vk_access_token")
            updated = updated.copy(
                preferTeams = teams,
                provider = if (teams) "vk-teams" else "vk",
                authMode = if (teams) "guest" else "account",
                mode = if (out.has("mode")) out.optString("mode", base.mode).ifBlank { base.mode } else base.mode,
                server = updated.server.copy(
                    host = out.optString("server").ifBlank { updated.server.host },
                    port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                    rawPort = out.optInt("raw_port", updated.server.rawPort).takeIf { it in 1..65535 } ?: updated.server.rawPort,
                    password = out.optString("password"),
                ),
                invite = if (teams) base.invite else hashesFrom(out).joinToString(","),
                vkAccessToken = nextToken,
                carrierConfig = out.toString(),
                obfs = when (out.optString("obfs")) {
                    "video" -> "rtp-srtp"
                    "audio" -> "rtp-chacha"
                    else -> updated.obfs
                },
            )
        } else if (protocol == "mrtt") {
            val provider = out.optString("provider", "vk").lowercase()
            updated = updated.copy(
                preferTeams = provider == "teams",
                provider = when (provider) {
                    "max" -> "max"
                    "teams", "vk-teams" -> "vk-teams"
                    else -> "vk"
                },
                server = updated.server.copy(
                    host = out.optString("server").ifBlank { updated.server.host },
                    port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                    password = out.optString("password"),
                ),
            )
        } else if (protocol == "freeturn") {
            val direct = out.optString("provider", "vk") == "direct"
            val nextToken = if (teams) "" else out.optString("vk_access_token")
            out.remove("vk_access_token")
            updated = updated.copy(
                preferTeams = !direct && teams,
                provider = if (direct) "manual" else "vk",
                carrier = if (direct) "direct" else "turn",
                mode = out.optString("tunnel_mode", base.mode).let { if (it == "tcp" || it == "udp") it else base.mode },
                server = updated.server.copy(
                    host = out.optString("server").ifBlank { updated.server.host },
                    port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                    password = out.optString("password"),
                ),
                invite = out.optString("links").ifBlank { if (teams) "" else base.invite },
                vkAccessToken = nextToken,
                carrierConfig = out.toString(),
                obfs = out.optString("obfs", base.obfs),
            )
        } else if (protocol == "openflux") {
            val oldTransports = parse(base.carrierConfig).optJSONArray("transports")
            val oldByType = mutableMapOf<String, JSONObject>()
            if (oldTransports != null) {
                for (i in 0 until oldTransports.length()) {
                    val item = oldTransports.optJSONObject(i) ?: continue
                    val type = item.optString("type")
                    if (type.isNotBlank()) oldByType[type] = item
                }
            }
            val rebuilt = JSONArray()
            for (kind in openFluxKinds) {
                val value = out.optString("transport_$kind").trim()
                if (value.isBlank()) continue
                val item = oldByType[kind]?.let { JSONObject(it.toString()) } ?: JSONObject().put("type", kind)
                if (kind == "direct") {
                    item.put("type", "direct")
                    item.put("dial", value)
                    item.remove("url")
                    if (!item.has("negotiate")) item.put("negotiate", true)
                } else {
                    item.put("type", kind)
                    item.put("url", value)
                    item.remove("dial")
                }
                rebuilt.put(item)
            }
            out.put("transports", rebuilt)
            for (kind in openFluxKinds) out.remove("transport_$kind")
            if (rebuilt.length() > 0) {
                val first = rebuilt.optJSONObject(0)
                val rawUrl = if (first?.optString("type") == "direct") "udp://${first.optString("dial")}" else first?.optString("url").orEmpty()
                val host = runCatching { java.net.URI(rawUrl).host }.getOrNull().orEmpty()
                updated = updated.copy(
                    carrierConfig = out.toString(),
                    invite = out.optString("secret"),
                    server = if (host.isNotBlank()) updated.server.copy(host = host) else updated.server,
                )
            } else {
                updated = updated.copy(carrierConfig = out.toString(), invite = out.optString("secret"))
            }
        } else if (protocol == "openfluxkey") {
            val doc = out.optString("doc_url").ifBlank {
                out.optJSONArray("doc_urls")?.optString(0).orEmpty()
            }
            val host = runCatching { java.net.URI(doc).host }.getOrNull().orEmpty()
            updated = updated.copy(
                carrierConfig = out.toString(),
                server = updated.server.copy(host = host.ifBlank { updated.server.host }, port = 443),
            )
        } else if (protocol == "olcrtc") {
            updated = updated.copy(
                provider = out.optString("provider").ifBlank { base.provider },
                room = updated.room.copy(url = out.optString("room")),
                server = updated.server.copy(password = out.optString("key")),
                carrierConfig = out.toString(),
            )
        } else if (protocol in setOf("dnstt", "vaydns", "slipstream", "soar", "masterdns", "stormdns", "cottendns")) {
            if (protocol == "soar") {
                out.put("domain", SoarConfig.normalizeZone(out.optString("domain")))
                out.put("soar", SoarConfig.normalize(out.optJSONObject("soar")))
            }
            val domain = out.optString("domain").trim()
            val host = if (domain.contains(',')) domain.substringBefore(',') else domain
            val secret = out.optString("pubkey").ifBlank { out.optString("server_public_key") }.ifBlank { out.optString("mkey") }
            updated = updated.copy(
                carrierConfig = out.toString(),
                server = updated.server.copy(host = host.ifBlank { updated.server.host }, password = secret),
            )
        } else if (protocol == "sstp") {
            updated = updated.copy(
                carrierConfig = out.toString(),
                turnUser = out.optString("username"),
                server = updated.server.copy(
                    host = out.optString("server").ifBlank { updated.server.host },
                    port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                    password = out.optString("password"),
                ),
            )
        } else if (protocol == "aivpn") {
            updated = updated.copy(carrierConfig = out.toString(), invite = out.optString("key"))
        } else if (protocol == "tots") {
            val config = out.optJSONObject("config") ?: JSONObject()
            config.put("version", 1)
            config.put("mtu", mtu.coerceIn(576, 1400))
            val peer = config.optString("peer").trim()
            val password = config.optString("password")
            val workers = out.optInt("workers", base.workers).coerceIn(1, 256)
            updated = updated.copy(
                carrierConfig = out.toString(),
                workers = workers,
                provider = config.optString("provider", "vk"),
                server = updated.server.copy(
                    host = peer.ifBlank { updated.server.host },
                    port = config.optInt("webrtc_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                    rawPort = config.optInt("turn_port", updated.server.rawPort).takeIf { it in 1..65535 } ?: updated.server.rawPort,
                    password = password,
                ),
                mtu = mtu.coerceIn(576, 1500),
            )
        } else if (protocol == "jorey") {
            val config = out.optJSONObject("config") ?: JSONObject()
            val wss = config.optString("wss").trim()
            val host = wss.substringBeforeLast(':', wss).trim('[', ']')
            updated = updated.copy(
                carrierConfig = out.toString(),
                server = updated.server.copy(host = host.ifBlank { updated.server.host }),
            )
        } else {
            updated = updated.copy(carrierConfig = out.toString())
        }
        return updated
    }

    fun workerValues(profile: Profile, cfg: JSONObject): List<Int> = when (protocolKey(profile)) {
        "qwdtt", "wdtt" -> {
            val max = if (isTeams(cfg)) 27 else 162
            (9..max step 9).toList()
        }
        "csqtt" -> listOf(5) + (10..100 step 10).toList()
        "wdttplus" -> {
            val limit = cfg.optInt("max_workers", 0).takeIf { it in 9..108 }?.let { it / 9 * 9 } ?: 108
            (9..limit step 9).toList()
        }
        "mrtt" -> (1..100).toList()
        "tots" -> (1..256).toList()
        else -> emptyList()
    }

    fun workerIndex(values: List<Int>, requested: Int): Int {
        if (values.isEmpty()) return 0
        val exact = values.indexOf(requested)
        if (exact >= 0) return exact
        return values.indices.minByOrNull { kotlin.math.abs(values[it] - requested) } ?: 0
    }

    fun getString(cfg: JSONObject, field: NativeField): String {
        val raw = getPath(cfg, field.key) ?: return field.defaultValue
        if (raw == JSONObject.NULL) return field.defaultValue
        return when {
            raw is JSONArray -> (0 until raw.length()).mapNotNull { raw.optString(it).takeIf { value -> value.isNotBlank() } }.joinToString("\n")
            raw is Boolean -> raw.toString()
            raw is Number && field.kind == NativeFieldKind.CHOICE && field.booleanValue -> raw.toString()
            else -> raw.toString()
        }
    }

    fun setString(cfg: JSONObject, field: NativeField, value: String) {
        when {
            field.kind == NativeFieldKind.BOOL || (field.kind == NativeFieldKind.CHOICE && field.booleanValue) -> {
                val checked = value.equals("true", true)
                putPath(cfg, field.key, checked)
                if (field.key == "prefer_teams" && !checked) {
                    if (cfg.optString("vk_auth") == "teams") cfg.remove("vk_auth")
                    if (cfg.optBoolean("teams", false)) cfg.remove("teams")
                }
            }
            field.kind == NativeFieldKind.NUMBER || field.kind == NativeFieldKind.SLIDER -> {
                val n = value.trim().toIntOrNull()
                if (n == null || value.isBlank()) removePath(cfg, field.key) else putPath(cfg, field.key, n)
            }
            field.array -> {
                val parts = if (field.key == "hashes") {
                    value.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
                } else if (field.key == "resolvers") {
                    value.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    value.lines().map { it.trim() }.filter { it.isNotEmpty() }
                }
                if (parts.isEmpty()) removePath(cfg, field.key)
                else putPath(cfg, field.key, JSONArray(parts))
            }
            field.kind == NativeFieldKind.JSON -> {
                val text = value.trim()
                if (text.isEmpty()) {
                    removePath(cfg, field.key)
                } else {
                    val parsed = runCatching { JSONObject(text) }.getOrNull()
                        ?: runCatching { JSONArray(text) }.getOrNull()
                    if (parsed != null) putPath(cfg, field.key, parsed)
                }
            }
            field.kind == NativeFieldKind.CHOICE && field.key.startsWith("options.") -> {
                val text = value.trim()
                if (text.isEmpty()) removePath(cfg, field.key)
                else when (text.lowercase()) {
                    "true" -> putPath(cfg, field.key, true)
                    "false" -> putPath(cfg, field.key, false)
                    else -> {
                        val number = text.toLongOrNull()
                        if (number != null) putPath(cfg, field.key, number) else putPath(cfg, field.key, text)
                    }
                }
            }
            else -> {
                val text = if (field.kind == NativeFieldKind.SECRET) value else value.trim()
                if (text.isEmpty()) removePath(cfg, field.key) else putPath(cfg, field.key, text)
            }
        }
    }

    fun parse(raw: String): JSONObject =
        raw.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    fun nativeTitle(protocol: String): String = when (protocol.lowercase()) {
        "openflux" -> "OpenFlux"
        "openfluxkey" -> "OpenFlux Key"
        "olcrtc" -> "olcRTC"
        "csqtt" -> "CSQTT"
        "mrtt" -> "MRTT"
        "qwdtt", "wdtt" -> "qWDTT"
        "wdttplus" -> "WDTT Plus"
        "freeturn" -> "FreeTurn"
        "dnstt" -> "DNSTT"
        "vaydns" -> "VayDNS"
        "slipstream" -> "Slipstream"
        "masterdns" -> "MasterDNS"
        "stormdns" -> "StormDNS"
        "cottendns" -> "CottenDNS"
        "soar" -> "Soar"
        "slipnet" -> "SlipNet"
        "s3bypass" -> UiText.get(R.string.ui_s3_profil)
        "aivpn" -> UiText.get(R.string.ui_ai_profil)
        "sstp" -> "SSTP"
        "tots" -> "ToTS"
        "jorey" -> "Jorey"
        else -> protocol.uppercase()
    }

    fun hashesFrom(cfg: JSONObject): List<String> {
        val raw = getPath(cfg, "hashes") ?: return emptyList()
        return when (raw) {
            is JSONArray -> (0 until raw.length()).map { raw.optString(it) }
            is String -> raw.split('\n', ',', ' ', ';').map { it }
            else -> emptyList()
        }.map { it.trim().substringAfterLast("join/").substringBefore("?").substringBefore("#").trim('/') }
            .filter { it.isNotEmpty() }.distinct()
    }

    fun getPath(cfg: JSONObject, path: String): Any? {
        if ('.' !in path) return if (cfg.has(path)) cfg.get(path) else null
        var current: JSONObject = cfg
        val parts = path.split('.')
        for (i in 0 until parts.size - 1) {
            val next = current.optJSONObject(parts[i]) ?: return null
            current = next
        }
        val leaf = parts.last()
        return if (current.has(leaf)) current.get(leaf) else null
    }

    private fun putPath(cfg: JSONObject, path: String, value: Any) {
        if ('.' !in path) {
            cfg.put(path, value)
            return
        }
        val parts = path.split('.')
        var current = cfg
        for (i in 0 until parts.size - 1) {
            val next = current.optJSONObject(parts[i])
            if (next == null) {
                val created = JSONObject()
                current.put(parts[i], created)
                current = created
            } else {
                current = next
            }
        }
        current.put(parts.last(), value)
    }

    private fun removePath(cfg: JSONObject, path: String) {
        if ('.' !in path) {
            cfg.remove(path)
            return
        }
        val parts = path.split('.')
        var current = cfg
        for (i in 0 until parts.size - 1) {
            current = current.optJSONObject(parts[i]) ?: return
        }
        current.remove(parts.last())
    }

    private fun fillText(cfg: JSONObject, key: String, value: String) {
        if (value.isBlank()) return
        val existing = if ('.' in key) getPath(cfg, key)?.toString() else cfg.optString(key)
        if (existing.isNullOrBlank()) putPath(cfg, key, value)
    }

    private fun fillHashes(cfg: JSONObject, invite: String) {
        if (invite.isBlank()) return
        val existing = getPath(cfg, "hashes")
        val empty = when (existing) {
            null -> true
            is JSONArray -> existing.length() == 0
            is String -> existing.isBlank()
            else -> false
        }
        if (empty) {
            cfg.put("hashes", JSONArray(invite.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }))
        }
    }

    private fun defaults(cfg: JSONObject, key: String, value: Any) {
        if (!cfg.has(key)) cfg.put(key, value)
    }

    private fun defaultValue(cfg: JSONObject, key: String, value: Any) {
        if (!cfg.has(key) || cfg.opt(key) == null || cfg.optString(key).isBlank()) cfg.put(key, value)
    }
}
