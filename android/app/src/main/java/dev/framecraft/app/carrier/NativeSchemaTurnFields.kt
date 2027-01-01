package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal val mrttFields = listOf(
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

internal val freeturnFields = listOf(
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
