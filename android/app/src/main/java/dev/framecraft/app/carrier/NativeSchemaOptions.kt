package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal val teamsOptions = choices(
    "false" to UiText.get(R.string.ui_akkaunt_vk),
    "true" to UiText.get(R.string.ui_vk_teams_bez_akkaunta),
)

internal val captchaOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski_s_oknom_brauzera_pri_neudache),
    "wv" to UiText.get(R.string.ui_okno_brauzera),
    "rjs" to UiText.get(R.string.ui_avtomaticheski),
)

internal val srtpOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski),
    "wrap" to "WRAP-SRTP",
    "dtls" to "DTLS-SRTP",
)

internal val tarvisFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "ios" to "iOS",
    "android" to "Android",
    "random" to UiText.get(R.string.ui_sluchaynyy),
)

internal val csqttFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "edge" to "Edge",
    "opera" to "Opera",
)

internal val goDnsOptions = choices(
    "yandex" to UiText.get(R.string.ui_yandeks),
    "cloudflare" to "Cloudflare",
    "google" to "Google",
    "doh-yandex" to UiText.get(R.string.ui_doh_yandeks),
    "doh-cloudflare" to "DoH Cloudflare",
    "doh-google" to "DoH Google",
    "operator" to UiText.get(R.string.ui_dns_operatora),
)

internal val backendTypes = choices(
    "socks" to "SOCKS5",
    "ssh" to "SSH",
    "shadowsocks" to "Shadowsocks",
)

internal val recordTypes = choices(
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

internal val encryptionOptions = listOf(
    "0" to UiText.get(R.string.ui_net_d0cd22),
    "1" to "XOR",
    "2" to "ChaCha20",
    "3" to "AES-128-GCM",
    "4" to "AES-192-GCM",
    "5" to "AES-256-GCM",
)

internal val openFluxKinds = listOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")

internal val openFluxTransportChoices = choices(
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

internal val olcrtcProviders = choices(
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

internal val olcrtcTransports = choices(
    "datachannel" to "DataChannel",
    "vp8channel" to "VP8",
    "seichannel" to "SEI",
    "videochannel" to UiText.get(R.string.ui_video),
)

internal val aivpnMasks = choices(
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

internal val freeturnProviders = choices(
    "vk" to UiText.get(R.string.ui_cherez_turn_zvonka_vk),
    "direct" to UiText.get(R.string.ui_napryamuyu_k_serveru),
)

internal val freeturnObf = choices(
    "none" to UiText.get(R.string.ui_vyklyuchena),
    "rtpopus" to "RTP Opus",
    "rtpopus2" to "RTP Opus 2",
    "rtpopus3" to "RTP Opus 3",
)

internal val dnsModeOptions = choices(
    "auto" to UiText.get(R.string.ui_avtomaticheski),
    "plain" to "UDP/53",
    "doh" to "DNS-over-HTTPS",
)

internal val engineOptions = choices(
    "qwdtt" to "qWDTT",
    "wdttplus" to "TARVIS (WDTT Plus)",
)
