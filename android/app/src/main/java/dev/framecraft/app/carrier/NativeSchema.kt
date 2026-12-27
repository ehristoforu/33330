package dev.framecraft.app.carrier

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

enum class NativeFieldKind { TEXT, SECRET, MULTILINE, NUMBER, BOOL, CHOICE, JSON, SLIDER }

data class NativeChoice(val value: String, val label: String)

data class NativeField(
    val key: String,
    val title: String,
    val kind: NativeFieldKind = NativeFieldKind.TEXT,
    val section: String = "Основное",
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
    section: String = "Основное",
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
    section: String = "Основное",
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.SECRET, section, hint, visible = visible)

private fun multiline(
    key: String,
    title: String,
    section: String = "Основное",
    hint: String = "",
    placeholder: String = "",
    array: Boolean = false,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.MULTILINE, section, hint, placeholder, array = array, visible = visible)

private fun number(
    key: String,
    title: String,
    section: String = "Основное",
    hint: String = "",
    default: String = "",
    min: Int? = null,
    max: Int? = null,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.NUMBER, section, hint, defaultValue = default, min = min, max = max, visible = visible)

private fun boolField(
    key: String,
    title: String,
    section: String = "Основное",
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
    section: String = "Основное",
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
    section: String = "Дополнительно",
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.JSON, section, hint, visible = visible)

private fun slider(key: String, title: String, section: String, hint: String = "") =
    NativeField(key, title, NativeFieldKind.SLIDER, section, hint)

private fun choices(vararg values: Pair<String, String>) = values.toList()

private fun stringAt(cfg: JSONObject, path: String, default: String = ""): String =
    NativeSchema.getPath(cfg, path)?.toString() ?: default

private val teamsOptions = choices(
    "false" to "Аккаунт VK",
    "true" to "VK Teams (без аккаунта)",
)

private val captchaOptions = choices(
    "auto" to "Автоматически, с окном браузера при неудаче",
    "wv" to "Окно браузера",
    "rjs" to "Автоматически",
)

private val srtpOptions = choices(
    "auto" to "Автоматически",
    "wrap" to "WRAP-SRTP",
    "dtls" to "DTLS-SRTP",
)

private val tarvisFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "ios" to "iOS",
    "android" to "Android",
    "random" to "Случайный",
)

private val csqttFingerprints = choices(
    "firefox" to "Firefox",
    "chrome" to "Chrome",
    "safari" to "Safari",
    "edge" to "Edge",
    "opera" to "Opera",
)

private val goDnsOptions = choices(
    "yandex" to "Яндекс",
    "cloudflare" to "Cloudflare",
    "google" to "Google",
    "doh-yandex" to "DoH Яндекс",
    "doh-cloudflare" to "DoH Cloudflare",
    "doh-google" to "DoH Google",
    "operator" to "DNS оператора",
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
    "0" to "Нет",
    "1" to "XOR",
    "2" to "ChaCha20",
    "3" to "AES-128-GCM",
    "4" to "AES-192-GCM",
    "5" to "AES-256-GCM",
)

private val openFluxKinds = listOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")

private val openFluxTransportChoices = choices(
    "yandex" to "Яндекс",
    "volga" to "Volga",
    "max" to "MAX",
    "boards" to "Доски",
    "mailru" to "Mail.ru",
    "mts" to "MTS Link",
    "telemost" to "Телемост",
    "cupsonline" to "Cupsonline",
    "avito" to "Avito",
    "yandex_multistream" to "Яндекс (несколько документов)",
)

private val olcrtcProviders = choices(
    "jitsi" to "Jitsi",
    "telemost" to "Телемост",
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
    "videochannel" to "Видео",
)

private val aivpnMasks = choices(
    "auto" to "Автоматически",
    "webrtc_zoom_v3" to "WebRTC Zoom v3",
    "quic_https_v2" to "QUIC HTTPS v2",
    "webrtc_yandex_telemost_v1" to "WebRTC Яндекс Телемост v1",
    "webrtc_vk_teams_v1" to "WebRTC VK Teams v1",
    "webrtc_sberjazz_v1" to "WebRTC Сбер Jazz v1",
    "telegram_calls_v1" to "Telegram Calls v1",
    "whatsapp_voip_v1" to "WhatsApp VoIP v1",
    "vk_video_v1" to "VK Видео v1",
    "sber_salute_v1" to "Сбер Salute v1",
    "avito_api_v1" to "Avito API v1",
)

private val freeturnProviders = choices(
    "vk" to "Через TURN звонка VK",
    "direct" to "Напрямую к серверу",
)

private val freeturnObf = choices(
    "none" to "Выключена",
    "rtpopus" to "RTP Opus",
    "rtpopus2" to "RTP Opus 2",
    "rtpopus3" to "RTP Opus 3",
)

private val dnsModeOptions = choices(
    "auto" to "Автоматически",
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
    text("name", "Название профиля"),
    boolChoice("prefer_teams", "Вход", "Вход", teamsOptions),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "56000"),
    secret("password", "Пароль", "Сервер"),
    secret(
        "vk_access_token", "VK access token", "Вход",
        hint = "Аккаунт VK использует собственные звонки (TURN). Войдите в VK или вставьте токен.",
        visible = { !schemaTeams(it) },
    ),
    choice(
        "mode", "Режим туннеля", "Протокол",
        options = choices("wg" to "WG", "raw" to "RAW"), default = "wg",
    ),
    number(
        "raw_port", "Порт RAW", "Протокол", min = 1, max = 65535, default = "56003",
        visible = { it.optString("mode", "wg") == "raw" },
    ),
    number("direct_port", "Порт Direct", "Протокол", min = 1, max = 65535, default = "56002"),
    choice(
        "turn_transport", "Транспорт TURN", "Транспорт",
        options = choices("udp" to "UDP", "tcp" to "TCP"), default = "tcp",
    ),
    choice(
        "obfs", "Обфускация", "Транспорт",
        options = choices("audio" to "Аудио", "video" to "Видео"), default = "audio",
    ),
    choice("captcha_mode", "Обработка капчи", "Транспорт", captchaOptions, "auto"),
    choice("go_dns", "DNS для VK", "Транспорт", goDnsOptions, "yandex"),
    choice(
        "vk_anon_path", "Авторизация VK", "Транспорт",
        options = choices("vkcalls" to "Звонок VK", "legacy" to "Капча"), default = "vkcalls",
    ),
    slider("workers", "Потоки", "Потоки", "Количество потоков (шаг 9). Применяется при следующем подключении."),
    text("device_id", "Идентификатор устройства", "Дополнительно"),
    secret("diag_key", "Ключ диагностики", "Дополнительно"),
    text("custom_turn_ips", "Серверы TURN", "Дополнительно", hint = "Через запятую; пусто — автоматически"),
)

private val csqttFields = listOf(
    text("name", "Название профиля"),
    boolChoice("prefer_teams", "Вход", "Вход", teamsOptions),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "46000"),
    secret("password", "Пароль", "Сервер"),
    multiline(
        "hashes", "Хэши VK (по одному в строке)", "Вход",
        hint = "До 6 хэшей. Не нужны для VK Teams.",
        array = true, visible = { !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", "Вход",
        hint = "Включает автоматический режим Auto JS.",
        visible = { !schemaTeams(it) },
    ),
    choice(
        "hash_source", "Источник хэшей", "Вход",
        options = choices("manual" to "Вручную", "auto_js" to "Auto JS"),
        default = "manual", visible = { !schemaTeams(it) },
    ),
    choice(
        "csqtt_version", "Версия CSQTT", "Протокол",
        options = choices(
            "2.5.0" to "CSQTT 2.5.0",
            "2.5.3" to "CSQTTR 2.5.3",
            "2.1.9" to "CSQTT 2.1.9",
        ),
        default = "2.5.0",
    ),
    choice(
        "turn_transport", "Транспорт TURN", "Транспорт",
        options = choices("udp" to "UDP", "tcp_tls" to "TCP/TLS"), default = "udp",
    ),
    choice("srtp_mode", "Режим SRTP", "Транспорт", srtpOptions, "auto"),
    choice(
        "obfs", "Обфускация", "Транспорт",
        options = choices("unified" to "Универсальная", "audio" to "Аудио", "video" to "Видео"),
        default = "unified",
    ),
    choice("fingerprint", "Отпечаток TLS", "Транспорт", csqttFingerprints, "firefox"),
    choice(
        "vk_anon_path", "Авторизация VK", "Транспорт",
        options = choices("vkcalls" to "Звонок VK", "legacy" to "Капча", "auto_js" to "Auto JS"),
        default = "vkcalls",
    ),
    choice("captcha_mode", "Обработка капчи", "Транспорт", captchaOptions, "auto"),
    slider("workers", "Потоки", "Потоки", "Значения: 5 или 10..100 с шагом 10."),
    text("client_ids", "Client ID VK", "Дополнительно", placeholder = "8202606,6287487"),
    text("custom_turn_ips", "Серверы TURN", "Дополнительно"),
    text("device_id", "Идентификатор устройства", "Дополнительно"),
    secret("diag_key", "Ключ диагностики", "Дополнительно"),
)

private val wdttPlusFields = listOf(
    text("name", "Название профиля"),
    boolChoice("prefer_teams", "Вход", "Вход", teamsOptions),
    choice(
        "engine", "Движок", "Вход",
        options = engineOptions, default = "qwdtt",
        hint = "Для ссылок wdtt:// старого формата",
        visible = { it.optBoolean("legacy") },
    ),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "56000"),
    secret("password", "Пароль", "Сервер"),
    multiline(
        "hashes", "Хэши VK (по одному в строке)", "Вход",
        hint = "До 4 хэшей. Не нужны для VK Teams.",
        array = true, visible = { !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", "Вход",
        hint = "TURN из привязанного аккаунта VK.",
        visible = { !schemaTeams(it) },
    ),
    choice(
        "mode", "Режим qWDTT", "Протокол",
        options = choices("wg" to "WG", "raw" to "RAW"), default = "wg",
        hint = "Когда профиль работает на движке qWDTT",
        visible = { it.optBoolean("legacy") && it.optString("engine", "qwdtt") == "qwdtt" },
    ),
    number(
        "raw_port", "Порт RAW", "Протокол", min = 1, max = 65535, default = "56003",
        visible = { it.optBoolean("legacy") && it.optString("engine", "qwdtt") == "qwdtt" },
    ),
    number("wg_port", "Порт WG", "Протокол", min = 1, max = 65535, default = "56001"),
    number("local_port", "Локальный порт", "Протокол", min = 1, max = 65535, default = "9000"),
    slider("workers", "Потоки", "Потоки", "Количество потоков (шаг 9, до 108)."),
    choice(
        "tcp_only", "Транспорт", "Транспорт",
        options = choices(
            "false" to "UDP и TCP",
            "true" to "Только TURN/TLS, TCP и MASQUE HTTP/2",
        ),
        default = "false",
    ),
    text("turn_sni", "Внешний SNI", "Транспорт", placeholder = "ya.ru"),
    choice(
        "rt_masque", "Резерв WARP MASQUE", "Транспорт",
        options = choices(
            "false" to "Выключен",
            "true" to "Включён (принимаю условия Cloudflare)",
        ),
        default = "false",
    ),
    boolField("rt_masque_server_bootstrap", "Загрузка через сервер", "Транспорт"),
    choice("captcha_mode", "Обработка капчи", "Транспорт", captchaOptions, "auto"),
    choice("fingerprint", "Отпечаток TLS", "Транспорт", tarvisFingerprints, "firefox"),
    text("client_ids", "Client ID VK", "Транспорт", placeholder = "6287487,8202606"),
    boolField("vkcalls_preflight", "Проверка VK Calls перед подключением", "Транспорт", default = true),
    text("device_id", "Идентификатор устройства", "Дополнительно"),
    number("max_workers", "Максимум потоков", "Дополнительно", min = 0, max = 108, default = "0"),
)

private val mrttFields = listOf(
    text("name", "Название профиля"),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "46000"),
    secret("password", "Пароль", "Сервер"),
    choice(
        "provider", "Провайдер", "Вход",
        options = choices(
            "vk" to "Аккаунт VK",
            "max" to "Аккаунт MAX",
            "teams" to "VK Teams (без аккаунта)",
        ),
        default = "vk",
    ),
    boolField("use_server", "Аккаунт сервера", "Вход", hint = "Использовать привязку сервера вместо своего аккаунта", default = true),
    slider("workers", "Потоки", "Потоки", "Количество потоков: 1..100."),
    choice(
        "turn_transport", "Транспорт TURN", "Транспорт",
        options = choices("udp" to "UDP", "tcp" to "TCP"), default = "udp",
    ),
    choice("srtp_mode", "Режим SRTP", "Транспорт", srtpOptions, "auto"),
    text("custom_turn_ips", "Серверы TURN", "Транспорт"),
    number("client_port", "Локальный порт", "Транспорт", min = 1, max = 65535, default = "9000"),
    text("device_id", "Идентификатор устройства", "Дополнительно"),
    secret("diag_key", "Ключ диагностики", "Дополнительно"),
    jsonField("server_access", "Параметры сервера (JSON)", "Дополнительно"),
    jsonField("binding", "Привязка сервера (JSON)", "Дополнительно"),
)

private val freeturnFields = listOf(
    text("name", "Название профиля"),
    choice(
        "provider", "Провайдер", "Вход",
        options = freeturnProviders, default = "vk",
    ),
    boolChoice(
        "prefer_teams", "Вход", "Вход", teamsOptions,
        visible = { it.optString("provider", "vk") != "direct" },
    ),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "56000"),
    secret("password", "Пароль", "Сервер"),
    multiline(
        "links", "Ссылки на звонки VK", "Вход",
        hint = "По одной в строке. Для VK Teams не нужны.",
        placeholder = "https://vk.com/call/join/...",
        visible = { it.optString("provider", "vk") != "direct" && !schemaTeams(it) },
    ),
    secret(
        "vk_access_token", "VK access token", "Вход",
        hint = "Токен привязанного аккаунта VK.",
        visible = { it.optString("provider", "vk") != "direct" && !schemaTeams(it) },
    ),
    number("threads", "Потоки", "Потоки", hint = "0..256", default = "12", min = 0, max = 256),
    number("streams_per_cred", "Потоков на учётку", "Потоки", default = "12", min = 0, max = 256),
    choice(
        "relay_transport", "Транспорт до TURN", "Транспорт",
        options = choices("tcp" to "TCP/TLS", "udp" to "UDP"), default = "tcp",
    ),
    choice(
        "tunnel_mode", "Режим", "Транспорт",
        options = choices(
            "udp" to "UDP: встроенный WireGuard",
            "tcp" to "TCP: первое звено цепочки",
        ),
        default = "udp",
    ),
    boolField(
        "bond", "Объединять сессии (bond)", "Транспорт",
        visible = { it.optString("tunnel_mode", "udp") == "tcp" },
    ),
    choice("obf_profile", "Обфускация", "Транспорт", freeturnObf, "none"),
    secret(
        "obf_key", "Ключ обфускации (64 HEX)", "Транспорт",
        visible = { it.optString("obf_profile", "none") != "none" },
    ),
    number(
        "obf_timing", "Задержка обфускации, мс", "Транспорт",
        default = "0", min = 0, visible = { it.optString("obf_profile", "none") != "none" },
    ),
    text("client_id", "Client ID", "Транспорт"),
    choice("dns_mode", "DNS клиента", "Транспорт", dnsModeOptions, "auto"),
    text("dns_servers", "DNS-серверы клиента", "Транспорт"),
    boolField("manual_captcha", "Ручная капча", "Транспорт"),
    text("turn_host", "TURN-сервер (необязательно)", "Транспорт"),
    multiline(
        "wg_config", "Конфигурация WireGuard или AmneziaWG", "Протокол",
        hint = "Пусто: свой профиль в цепочке",
    ),
    jsonField("kcp", "KCP (JSON)", "Дополнительно", visible = { it.optString("tunnel_mode", "udp") == "tcp" }),
)

private val openFluxFields = listOf(
    text("name", "Название профиля"),
    secret("secret", "Секрет", "Протокол", hint = "Минимум 16 символов, если задан"),
    boolField("negotiate", "Согласование транспорта", "Протокол"),
    text("context", "Контекст", "Протокол"),
    multiline("transport_yandex", "Яндекс: URL", "Транспорты"),
    multiline("transport_vyandex", "VYandex: URL", "Транспорты"),
    multiline("transport_boards", "Доски: URL", "Транспорты"),
    multiline("transport_mailru", "Mail.ru: URL", "Транспорты"),
    multiline("transport_cupsonline", "Cupsonline: URL", "Транспорты"),
    multiline("transport_avito", "Avito: URL", "Транспорты"),
    multiline("transport_telemost", "Телемост: URL", "Транспорты"),
    multiline("transport_direct", "Direct: адрес", "Транспорты", placeholder = "host:port"),
)

private val openFluxKeyFields = listOf(
    text("name", "Название профиля"),
    choice("transport", "Транспорт", "Протокол", openFluxTransportChoices, "yandex"),
    multiline(
        "doc_url", "Ссылка на документ или доску", "Документ",
        visible = { it.optString("transport", "yandex") != "max" && it.optString("transport", "yandex") != "yandex_multistream" },
    ),
    multiline(
        "doc_urls", "Ссылки на документы (по одной в строке)", "Документ",
        hint = "Минимум две ссылки на документы или доски.",
        array = true,
        visible = { it.optString("transport", "yandex") == "yandex_multistream" },
    ),
    secret(
        "max_token", "Токен аккаунта MAX", "MAX",
        visible = { it.optString("transport", "yandex") == "max" },
    ),
    number(
        "max_uid", "ID собеседника MAX", "MAX", default = "0",
        visible = { it.optString("transport", "yandex") == "max" },
    ),
    text("control_url", "Control URL", "Протокол"),
    secret("key_token", "Ключ подключения", "Протокол"),
    boolField("e2e_encryption", "Сквозное шифрование ключом", "Протокол"),
)

private val olcrtcFields = listOf(
    text("name", "Название профиля"),
    choice("provider", "Провайдер", "Протокол", olcrtcProviders, "jitsi"),
    choice("transport", "Транспорт", "Протокол", olcrtcTransports, "datachannel"),
    text("room", "Комната / ссылка", "Протокол"),
    secret("key", "Ключ (64 HEX)", "Протокол"),
    secret("token", "Токен сервиса", "Протокол"),
    text("channel", "Канал комнаты", "Протокол"),
    text("dns", "DNS", "Протокол", placeholder = "8.8.8.8:53"),
    text("device_id", "Идентификатор устройства", "Протокол"),
    number("options.vp8-fps", "VP8: кадров/с", "VP8", default = "30", min = 1, max = 120, visible = { it.optString("transport") == "vp8channel" }),
    number("options.vp8-batch", "VP8: кадров в пакете", "VP8", default = "64", min = 1, max = 64, visible = { it.optString("transport") == "vp8channel" }),
    number("options.fps", "SEI: кадров/с", "SEI", default = "30", min = 1, max = 120, visible = { it.optString("transport") == "seichannel" }),
    number("options.batch", "SEI: кадров в пакете", "SEI", default = "64", min = 1, max = 64, visible = { it.optString("transport") == "seichannel" }),
    number("options.frag", "SEI: размер фрагмента", "SEI", default = "900", min = 1, max = 65535, visible = { it.optString("transport") == "seichannel" }),
    number("options.ack-ms", "SEI: ожидание ACK, мс", "SEI", default = "2000", min = 1, max = 60000, visible = { it.optString("transport") == "seichannel" }),
    choice(
        "options.video-codec", "Кодек видео", "Видео",
        options = choices("qrcode" to "QR", "tile" to "Tile"), default = "qrcode",
        visible = { it.optString("transport") == "videochannel" },
    ),
    number("options.video-w", "Видео: ширина", "Видео", default = "1920", min = 1, max = 4096, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-h", "Видео: высота", "Видео", default = "1080", min = 1, max = 4096, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-fps", "Видео: кадров/с", "Видео", default = "30", min = 1, max = 120, visible = { it.optString("transport") == "videochannel" }),
    number("options.video-qr-size", "QR: размер фрагмента (0 — авто)", "Видео", default = "0", min = 0, max = 65535, visible = { it.optString("transport") == "videochannel" }),
    choice(
        "options.video-qr-recovery", "Восстановление QR", "Видео",
        options = choices(
            "low" to "Низкое",
            "medium" to "Среднее",
            "high" to "Высокое",
            "highest" to "Максимальное",
        ),
        default = "low", visible = { it.optString("transport") == "videochannel" },
    ),
    number(
        "options.video-tile-module", "Tile: размер модуля", "Видео",
        default = "4", min = 1, max = 270,
        visible = { it.optString("transport") == "videochannel" && stringAt(it, "options.video-codec", "qrcode") == "tile" },
    ),
    number(
        "options.video-tile-rs", "Tile: восстановление, %", "Видео",
        default = "0", min = 0, max = 200,
        visible = { it.optString("transport") == "videochannel" && stringAt(it, "options.video-codec", "qrcode") == "tile" },
    ),
)

private fun dnsBackendFields(typeProvider: () -> String) = listOf(
    choice(
        "backend.type", "Сервис на сервере", "Серверное подключение",
        options = backendTypes, default = "socks",
        visible = { typeProvider() !in setOf("masterdns", "cottendns", "soar") },
    ),
    text("backend.user", "Логин", "Серверное подключение", visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh") }),
    secret("backend.password", "Пароль", "Серверное подключение", visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh", "shadowsocks") }),
    multiline("backend.pk", "Приватный ключ SSH", "Серверное подключение", visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") == "ssh" }),
    choice(
        "backend.method", "Метод шифрования", "Серверное подключение",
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
    text("name", "Название профиля"),
    text("domain", "Домен туннеля", "Протокол"),
    secret("mkey", "Ключ шифрования", "Протокол"),
    choice("encryption", "Шифрование", "Протокол", encryptionOptions, "1"),
    multiline("resolvers", "DNS-резолверы", "DNS", array = true),
    choice(
        "options.RESOLVER_BALANCING_STRATEGY", "Выбор резолверов", "DNS",
        options = choices(
            "" to "По умолчанию", "1" to "Случайно", "2" to "По кругу",
            "3" to "Меньше потерь", "4" to "Меньше задержка", "5" to "Гибридная оценка",
            "6" to "Потери, затем задержка", "7" to "Лучшие по потерям, случайно",
            "8" to "Лучшие по потерям, по кругу",
        ),
        default = "",
    ),
    number("options.PACKET_DUPLICATION_COUNT", "Дублирование пакетов (1–10)", "DNS", min = 0, max = 10),
    number("options.SETUP_PACKET_DUPLICATION_COUNT", "Дублирование пакетов установки потока", "DNS", min = 0, max = 10),
    choice(
        "options.UPLOAD_COMPRESSION_TYPE", "Сжатие отправки", "DNS",
        options = choices("" to "По умолчанию", "0" to "Нет", "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.DOWNLOAD_COMPRESSION_TYPE", "Сжатие приёма", "DNS",
        options = choices("" to "По умолчанию", "0" to "Нет", "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.BASE_ENCODE_DATA", "Base-кодирование данных", "DNS",
        options = choices("" to "По умолчанию", "true" to "Включено", "false" to "Выключено"),
        default = "",
    ),
    number("options.MIN_UPLOAD_MTU", "MTU отправки: минимум", "DNS", min = 0),
    number("options.MAX_UPLOAD_MTU", "MTU отправки: максимум", "DNS", min = 0),
    number("options.MIN_DOWNLOAD_MTU", "MTU приёма: минимум", "DNS", min = 0),
    number("options.MAX_DOWNLOAD_MTU", "MTU приёма: максимум", "DNS", min = 0),
    jsonField("options", "Другие параметры MasterDNS (JSON)", "Дополнительно"),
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
    "" to "По умолчанию", "0" to "Нет", "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB",
)

private fun engineTuningFields(includeMtuWeighted: Boolean): List<NativeField> {
    val strategies = mutableListOf("" to "По умолчанию", "1" to "Случайно", "2" to "По кругу", "3" to "Меньше потерь", "4" to "Меньше задержка")
    if (includeMtuWeighted) strategies += "5" to "MTU-взвешенный"
    return listOf(
        choice("options.RESOLVER_BALANCING_STRATEGY", "Выбор резолверов", "Тюнинг", strategies.toList(), ""),
        number("options.UPLOAD_PACKET_DUPLICATION_COUNT", "Дублирование отправки (1–30)", "Тюнинг", min = 1, max = 30),
        number("options.DOWNLOAD_PACKET_DUPLICATION_COUNT", "Дублирование приёма (1–30)", "Тюнинг", min = 1, max = 30),
        number("options.UPLOAD_SETUP_PACKET_DUPLICATION_COUNT", "Дублирование установки отправки", "Тюнинг", min = 1, max = 30),
        number("options.DOWNLOAD_SETUP_PACKET_DUPLICATION_COUNT", "Дублирование установки приёма", "Тюнинг", min = 1, max = 30),
        choice("options.UPLOAD_COMPRESSION_TYPE", "Сжатие отправки", "Тюнинг", compressionChoices, ""),
        choice("options.DOWNLOAD_COMPRESSION_TYPE", "Сжатие приёма", "Тюнинг", compressionChoices, ""),
        choice("options.BASE_ENCODE_DATA", "Base-кодирование данных", "Тюнинг", choices("" to "По умолчанию", "true" to "Включено", "false" to "Выключено"), ""),
        number("options.MIN_UPLOAD_MTU", "MTU отправки: минимум", "Тюнинг", min = 0, max = 65535),
        number("options.MAX_UPLOAD_MTU", "MTU отправки: максимум", "Тюнинг", min = 0, max = 65535),
        number("options.MIN_DOWNLOAD_MTU", "MTU приёма: минимум", "Тюнинг", min = 0, max = 65535),
        number("options.MAX_DOWNLOAD_MTU", "MTU приёма: максимум", "Тюнинг", min = 0, max = 65535),
        jsonField("options", "Другие параметры движка (JSON)", "Дополнительно"),
    )
}

private val cottendnsBaseFields = listOf(
    text("name", "Название профиля"),
    text("domain", "Домен туннеля", "Протокол"),
    secret("mkey", "Ключ шифрования", "Протокол"),
    choice("encryption", "Шифрование", "Протокол", encryptionOptions, "1"),
    choice(
        "cotten.configPreset", "Пресет CottenDNS", "CottenDNS",
        options = choices(
            "default" to "Обычный",
            "speed" to "Скорость",
            "survival" to "Выживание",
            "tcp-survival" to "TCP-выживание",
            "master-storm" to "Master/Storm (совместимость)",
        ),
        default = "default",
    ),
    choice(
        "cotten.tunnelMode", "Режим туннеля", "CottenDNS",
        options = choices("legacy" to "Классический", "cottenmax" to "CottenMax"),
        default = "legacy",
    ),
    choice(
        "cotten.transportMode", "Транспорт резолверов", "CottenDNS",
        options = choices(
            "preset" to "Из пресета", "auto" to "Авто: UDP, затем TCP", "udp" to "UDP/53",
            "tcp" to "TCP/53", "dot" to "DoT", "doh" to "DoH", "doh3" to "DoH3", "doq" to "DoQ",
        ),
        default = "preset",
    ),
    choice(
        "cotten.deliveryMode", "Типы DNS-записей", "CottenDNS",
        options = choices(
            "preset" to "Из пресета", "txt" to "TXT", "txt-cname" to "TXT + CNAME",
            "txt-https" to "TXT + HTTPS", "txt-aaaa" to "TXT + AAAA", "all" to "Все",
        ),
        default = "preset",
    ),
    choice(
        "cotten.qnameMode", "Форма имени запроса", "CottenDNS",
        options = choices("preset" to "Из пресета", "off" to "Классическая (63)", "moderate" to "Средняя (42)", "aggressive" to "Короткая (32)"),
        default = "preset",
    ),
    choice(
        "cotten.ipMode", "Семейство адресов резолверов", "CottenDNS",
        options = choices("preset" to "Авто", "auto" to "IPv4 с резервом IPv6", "dual" to "IPv4 + IPv6", "ipv4" to "Только IPv4", "ipv6" to "Только IPv6"),
        default = "preset",
    ),
    choice(
        "cotten.queryRateLimit", "Лимит DNS-запросов, запросов/с", "CottenDNS",
        options = choices("off" to "Выключен", "2" to "2", "3" to "3", "5" to "5", "8" to "8", "10" to "10"),
        default = "off",
    ),
    choice(
        "cotten.queryRateScope", "Область лимита запросов", "CottenDNS",
        options = choices("total" to "Все запросы", "resolver" to "На резолвер", "domain" to "На домен"),
        default = "total",
    ),
    choice(
        "cotten.timingMask", "Настройка таймингов", "CottenDNS",
        options = choices("off" to "Выключена", "light" to "Лёгкая", "strong" to "Сильная"),
        default = "off",
    ),
    number("cotten.backgroundScanParallelism", "Фоновый скан резолверов", "CottenDNS", min = 1, max = 100, default = "1"),
    text("cotten.resolverTlsServerName", "TLS-имя резолвера (SNI)", "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverTlsPin", "TLS pin (base64 SHA-256)", "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoTPort", "Порт DoT/DoQ", "CottenDNS", default = "853", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPort", "Порт DoH", "CottenDNS", default = "443", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPath", "Путь DoH", "CottenDNS", default = "/dns-query", visible = ::encryptedResolverVisible),
)

private val cottenMaxFields = listOf(
    choice(
        "cotten.cottenMaxOptions.trafficProfile", "Профиль трафика", "CottenMax",
        options = choices("full" to "Full (полный)", "low" to "Low (экономный)"),
        default = "full", visible = ::cottenMaxVisible,
    ),
    number("cotten.cottenMaxOptions.lowReductionPercent", "Снижение трафика Low, %", "CottenMax", min = 10, max = 90, default = "35", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.standbyDomains", "Резервные домены через запятую", "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.failoverAfterMs", "Переключение домена, мс", "CottenMax", min = 100, max = 60000, default = "3000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.safeQName", "Безопасная длина QNAME", "CottenMax", min = 64, max = 253, default = "101", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxQName", "Максимальная длина QNAME", "CottenMax", min = 64, max = 253, default = "253", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxAnswer", "Максимальный ответ DNS, байт", "CottenMax", min = 512, max = 1232, default = "1232", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxPathWindow", "Окно на путь резолвера", "CottenMax", min = 1, max = 1024, default = "256", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxInflight", "Запросов в полёте", "CottenMax", min = 1, max = 4096, default = "256", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.fecDownloadEnabled", "FEC на приём", "CottenMax", default = false, visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecDataShards", "FEC: data shards", "CottenMax", min = 2, max = 16, default = "4", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecParityShards", "FEC: parity shards", "CottenMax", min = 1, max = 4, default = "1", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.sessionIdleMs", "Тайм-аут простоя сессии, мс", "CottenMax", min = 1000, max = 90000, default = "90000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.holdMs", "Удержание опроса, мс", "CottenMax", min = 0, max = 1500, default = "500", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryEnabled", "Автопоиск резолверов", "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCountry", "Страна автопоиска (IR или пусто)", "CottenMax", placeholder = "IR", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoverySampleRanges", "Примеров диапазонов", "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryCacheEnabled", "Кэш автопоиска", "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryNetworkId", "ID сети для кэша", "CottenMax", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCandidates", "Кандидаты автопоиска через запятую", "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryWant", "Цель автопоиска: резолверов", "CottenMax", min = 1, max = 4096, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryConcurrency", "Параллельность автопоиска", "CottenMax", min = 1, max = 64, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryPaceMs", "Пауза автопоиска, мс", "CottenMax", min = 1, max = 60000, default = "20", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.dnsPaddingBlockSize", "Размер DNS-паддинга", "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.labelCountJitter", "Случайное число меток", "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.qnameLossGuard", "Защита QNAME от потерь", "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.doh3FallbackToDoh", "DoH3 с откатом на DoH", "CottenMax", default = false, visible = ::cottenMaxVisible),
)

private val cottendnsFields = cottendnsBaseFields + cottenMaxFields + engineTuningFields(includeMtuWeighted = true)

private val stormDnsFields = listOf(
    text("name", "Название профиля"),
    text("domain", "Домен туннеля", "Протокол"),
    secret("mkey", "Ключ шифрования", "Протокол"),
    choice("encryption", "Шифрование", "Протокол", encryptionOptions, "1"),
) + engineTuningFields(includeMtuWeighted = false) + listOf(
    multiline("resolvers", "DNS-резолверы", "DNS", hint = "По одному в строке; пусто — системные", array = true),
)

private fun dnsFieldsFor(protocol: String): List<NativeField> {
    val base = mutableListOf<NativeField>()
    base += text("name", "Название профиля")
    base += text("domain", "Домен туннеля", "Протокол")
    if (protocol == "dnstt" || protocol == "vaydns") {
        base += text("pubkey", "Публичный ключ сервера", "Протокол", placeholder = "64 hex-символа")
    }
    if (protocol == "slipstream") {
        base += multiline("cert", "Сертификат сервера (PEM)", "Протокол")
        base += boolField("authoritative", "Резолвер — авторитетный сервер", "Протокол")
        base += choice(
            "congestion_control", "Управление перегрузкой", "Протокол",
            options = choices("bbr" to "BBR", "dcubic" to "DCUBIC"), default = "bbr",
        )
        base += number("keep_alive_interval", "Keepalive QUIC, мс", "Протокол", min = 0)
    }
    if (protocol == "vaydns") {
        base += choice("record_type", "Тип DNS-записи", "Протокол", recordTypes, "txt")
        base += boolField("dnstt_compat", "Совместимость с DNSTT", "Протокол")
        base += number("clientid_size", "Размер ClientID, байт", "Протокол", default = "2", min = 0)
        base += text("idle_timeout", "Тайм-аут простоя", "Протокол")
        base += text("keepalive", "Интервал keepalive", "Протокол")
    }
    if (protocol == "soar") {
        base += text("pubkey", "Публичный ключ сервера", "Протокол", placeholder = "base64 Ed25519")
        base += choice(
            "soar.transport", "Транспорт DNS-резолвера", "Soar",
            options = choices(
                "auto" to "Авто: UDP с переходом на TCP",
                "on" to "UDP и TCP вместе",
                "only" to "Только TCP",
                "off" to "Только UDP",
            ),
            default = "auto",
        )
        base += boolField("soar.discovery", "Искать рабочие резолверы", "Soar", default = true)
        base += text("soar.country", "Страна сети (IR или пусто)", "Soar", placeholder = "IR", default = "IR")
        base += number("soar.discoveryWant", "Целевых живых резолверов", "Soar", default = "2", min = 1, max = 32)
        base += number("soar.discoveryConcurrency", "Параллельность поиска", "Soar", default = "2", min = 1, max = 16)
        base += number("soar.discoveryPaceMs", "Пауза между попытками, мс", "Soar", default = "1000", min = 100, max = 5000)
        base += number("soar.maxInflight", "Запросов в полёте (всего)", "Soar", default = "128", min = 8, max = 1024)
        base += number("soar.maxPathWindow", "Окно на путь резолвера", "Soar", default = "32", min = 2, max = 128)
        base += number("soar.maxAnswer", "Максимальный ответ DNS, байт", "Soar", default = "1232", min = 512, max = 1232)
        base += number("soar.maxQName", "Максимальная длина имени запроса", "Soar", default = "253", min = 101, max = 253)
        base += number("soar.safeQName", "Начальная безопасная длина имени", "Soar", default = "101", min = 101, max = 253)
        base += number("soar.holdMs", "Удержание опроса, мс", "Soar", default = "500", min = 100, max = 1500)
        base += number("soar.maxStreams", "Максимум TCP-потоков", "Soar", default = "128", min = 8, max = 256)
        base += number("soar.streamWindowKiB", "Окно приёма потока, КиБ", "Soar", default = "256", min = 64, max = 1024)
        base += number("soar.sendBufferKiB", "Буфер отправки потока, КиБ", "Soar", default = "64", min = 32, max = 1024)
        base += number("soar.sessionIdleSeconds", "Тайм-аут простоя сессии, с", "Soar", default = "90", min = 15, max = 110)
        base += number("soar.dialTimeoutSeconds", "Тайм-аут подключения, с", "Soar", default = "90", min = 5, max = 120)
    }
    base += multiline("resolvers", "DNS-резолверы", "DNS", hint = "По одному в строке; пусто — системные", array = true)
    if (protocol !in setOf("masterdns", "cottendns", "soar")) {
        base += dnsBackendFields { protocol }
    }
    return base
}

private val s3Fields = listOf(
    text("name", "Название профиля"),
    text("storage.endpoint", "Адрес хранилища (endpoint)", "Хранилище"),
    text("storage.region", "Регион", "Хранилище", default = "ru-central1"),
    text("storage.bucket", "Корзина (bucket)", "Хранилище"),
    text("storage.prefix", "Префикс", "Хранилище", default = "framecraft"),
    text("storage.sessionsDir", "Каталог сессий", "Хранилище", default = "sessions"),
    secret("storage.accessKey", "Access Key", "Хранилище"),
    secret("storage.secretKey", "Secret Key", "Хранилище"),
    number("tuning.pollIntervalMs", "Опрос хранилища, мс", "Тюнинг", default = "100", min = 0),
    number("tuning.writeIntervalMs", "Запись в хранилище, мс", "Тюнинг", default = "80", min = 0),
    number("tuning.idleTimeoutSec", "Тайм-аут простоя, с", "Тюнинг", default = "3600", min = 0),
    number("tuning.maxFileSizeBytes", "Наибольший объект, байт", "Тюнинг", default = "16777216", min = 0),
    jsonField("tuning", "Другие параметры тюнинга (JSON)", "Дополнительно"),
    jsonField("storage", "Другие параметры хранилища (JSON)", "Дополнительно"),
)

private val aivpnFields = listOf(
    text("name", "Название профиля"),
    text("key", "Ключ подключения (aivpn://…)", "Протокол"),
    choice("mask", "Профиль трафика", "Протокол", aivpnMasks, "auto"),
    boolField("polymorphic", "Полиморфный профиль на основе выбранного", "Протокол"),
    number("adaptive_level", "Уровень адаптации", "Протокол", default = "0", min = 0, max = 3),
    text("dns", "DNS через запятую", "Протокол", placeholder = "1.1.1.1,8.8.8.8"),
)

private val sstpFields = listOf(
    text("name", "Название профиля"),
    text("server", "Сервер", "Сервер"),
    number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "443"),
    text("username", "Имя пользователя", "Сервер"),
    secret("password", "Пароль", "Сервер"),
    text("sni", "SNI (Server Name)", "Протокол"),
    boolField("allow_insecure", "Разрешить недоверенный сертификат", "Протокол"),
    boolField("use_server_dns", "Использовать DNS сервера", "Протокол"),
)

private val totsProviders = choices(
    "vk" to "VK Calls",
    "vk-workspace" to "VK WorkSpace",
    "jazz" to "SaluteJazz",
    "ya-docs" to "Яндекс Документы",
    "mail-docs" to "Mail.ru Документы",
    "cups" to "Cups",
    "max" to "MAX",
    "telemost" to "Телемост",
    "wb-chat" to "WB Chat",
    "mine-turns" to "Свои TURN",
    "dion" to "Dion",
)

private val totsFields = listOf(
    text("name", "Название профиля"),
    text("config.peer", "Сервер (IP)", "Сервер"),
    number("config.webrtc_port", "Порт WebRTC", "Сервер", min = 1, max = 65535),
    number("config.turn_port", "Порт TURN", "Сервер", min = 1, max = 65535),
    secret("config.password", "Пароль", "Сервер"),
    text("config.device_id", "ID устройства (UUID)", "Сервер"),
    choice("config.provider", "Основной провайдер", "Провайдеры", totsProviders, "vk"),
    jsonField(
        "config.provider_data", "Данные провайдеров (JSON)", "Провайдеры",
        hint = "Объект по именам провайдеров: vk, jazz, ya-docs, mail-docs, cups, max, wb-chat, vk-workspace, mine-turns, dion.",
    ),
    slider("workers", "Потоки", "Потоки", "Количество потоков: 1..256."),
    jsonField(
        "workers_percent", "Распределение потоков (JSON)", "Потоки",
        hint = "Необязательно. Например {\"vk\":\"50\",\"jazz\":\"50\"}; сумма 100.",
    ),
    boolField("relay_only", "Только relay-провайдеры", "Протокол"),
    text("egress_interface", "Сетевой интерфейс (необязательно)", "Протокол"),
    boolField("no_egress_pinning", "Не привязывать исходящий интерфейс", "Протокол"),
    text("wb_session_file", "Файл сессии WB Chat", "Файлы", hint = "Относительно каталога приложения или абсолютный путь.", placeholder = "session.wb-session"),
    text("max_turn_file", "Файл TURN MAX", "Файлы", placeholder = "max-turn.json"),
    text("dion_session_file", "Файл сессии Dion", "Файлы", placeholder = "dion-session.json"),
    text("dion_turn_file", "Файл TURN Dion", "Файлы", placeholder = "dion-turn.json"),
)

private val joreyFields = listOf(
    text("name", "Название профиля"),
    text("config.wss", "Адрес WSS", "Сервер", placeholder = "host:4141"),
    text("config.https", "Адрес HTTPS", "Сервер", placeholder = "host:4142"),
    text("config.tlsName", "Имя TLS-сертификата", "Сервер", placeholder = "localhost"),
    text("config.seed", "Сид стратегии", "Протокол"),
    multiline(
        "config.caPem", "Сертификат CA (PEM)", "Протокол",
        hint = "Публичный сертификат сервера Jorey.",
    ),
    secret("config.psk", "PSK (64 hex)", "Протокол"),
    text("config.clientId", "ID клиента (необязательно)", "Протокол"),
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
            text("name", "Название профиля"),
            text("server", "Сервер", "Сервер"),
            number("server_port", "Порт сервера", "Сервер", min = 1, max = 65535, default = "56000"),
            secret("password", "Пароль", "Сервер"),
            text("device_id", "Идентификатор устройства", "Дополнительно"),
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
        "s3bypass" -> "S3-профиль"
        "aivpn" -> "AI-профиль"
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
