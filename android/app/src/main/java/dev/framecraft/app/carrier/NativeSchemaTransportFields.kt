package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal val openFluxFields = listOf(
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

internal val openFluxKeyFields = listOf(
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

internal val olcrtcFields = listOf(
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
