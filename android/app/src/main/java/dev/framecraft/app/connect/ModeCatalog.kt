package dev.framecraft.app.connect

data class ModeOption(
    val key: String,
    val label: String,
    val description: String,
)

data class EndpointOption(
    val key: String,
    val label: String,
    val endpoint: String,
)

data class PresetOption(
    val key: String,
    val label: String,
)

data class AwgJunk(
    val jc: Int,
    val jmin: Int,
    val jmax: Int,
)

object BaseModeCatalog {
    const val BASE = "base"
    const val AUTOWARP = "autowarp"
    const val AETHER = "aether"
    const val PROTON = "proton"
    const val MOZILLA = "mozilla"
    const val PSIPHON = "psiphon"
    const val LANTERN = "lantern"
    const val MASQUE = "masque"
    const val HYBRID = "hybrid"
    const val AUTO = "auto"

    val options = listOf(
        ModeOption(BASE, "Базовый", "Локальный движок со стратегиями"),
        ModeOption(AUTO, "Авто", "Выберет рабочий режим по проверке каналов"),
        ModeOption(HYBRID, "Гибрид", "Базовый сразу, WARP в фоне для выбранных сервисов"),
        ModeOption(AUTOWARP, "WARP", "Автономный WARP: ключ и точка входа подбираются автоматически"),
        ModeOption(MASQUE, "MASQUE", "WARP поверх HTTP/3 или HTTP/2"),
        ModeOption(AETHER, "Aether", "WARP через Aether с выбором страны выхода"),
        ModeOption(PROTON, "Proton", "Бесплатные серверы Proton на 24 часа"),
        ModeOption(MOZILLA, "Guardian", "Бесплатные серверы Guardian по аккаунту"),
        ModeOption(PSIPHON, "Psiphon", "Публичные серверы Psiphon с обходом блокировок"),
        ModeOption(LANTERN, "Lantern", "Публичные серверы Lantern с авто-выбором"),
    )

    fun normalize(key: String): String = when (key.trim().lowercase()) {
        AUTOWARP, "warp", "awg", "auto-warp", "warp-auto" -> AUTOWARP
        AETHER, "aether-warp" -> AETHER
        PROTON, "protonvpn", "proton-vpn", "proton_vpn" -> PROTON
        MOZILLA, "mozillavpn", "mozilla-vpn", "mozilla_vpn", "firefox", "fxa" -> MOZILLA
        PSIPHON, "psiphonvpn", "psiphon-vpn", "psiphon_vpn" -> PSIPHON
        LANTERN, "lanternvpn", "lantern-vpn", "lantern_vpn", "radiance" -> LANTERN
        MASQUE -> MASQUE
        HYBRID -> HYBRID
        AUTO -> AUTO
        else -> BASE
    }

    fun option(key: String): ModeOption = options.firstOrNull { it.key == normalize(key) } ?: options.first()

    fun label(key: String): String = option(key).label

    val verifiedEndpoints = listOf(
        "162.159.192.2:1014",
        "188.114.96.2:859",
        "188.114.97.2:890",
        "162.159.193.2:908",
        "162.159.192.2:854",
        "188.114.96.1:4500",
        "188.114.97.1:4500",
        "162.159.192.1:500",
        "188.114.96.1:500",
        "188.114.97.1:500",
        "162.159.192.1:4500",
        "162.159.193.2:1014",
        "162.159.193.1:500",
        "162.159.193.1:4500",
    )

    val endpoints = listOf(
        EndpointOption("auto", "Авто · Cloudflare", ""),
        EndpointOption("engage", "Cloudflare · 192.1:500", "162.159.192.1:500"),
        EndpointOption("anycast-1", "Cloudflare · 192.2:1014", "162.159.192.2:1014"),
        EndpointOption("anycast-2", "Cloudflare · 96.1:4500", "188.114.96.1:4500"),
        EndpointOption("anycast-3", "Cloudflare · 193.2:908", "162.159.193.2:908"),
        EndpointOption("custom", "Свой адрес", ""),
    )

    val junkPresets = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("light", "Лёгкая"),
        PresetOption("medium", "Средняя"),
        PresetOption("strong", "Сильная"),
        PresetOption("aggressive", "Максимальная"),
        PresetOption("off", "Выкл"),
    )

    val i1Presets = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("off", "Выкл"),
        PresetOption("compact", "Компактный QUIC"),
        PresetOption("full", "Полный QUIC"),
        PresetOption("dynamic", "Динамический"),
        PresetOption("dual-dns", "Двойной DNS/STUN"),
        PresetOption("dual-quic", "STUN + QUIC"),
    )

    val masqueTransports = listOf(
        PresetOption("auto", "Авто (H3 → H2)"),
        PresetOption("http3", "HTTP/3"),
        PresetOption("http2", "HTTP/2"),
    )

    val aetherProtocols = listOf(
        PresetOption("gool", "Gool"),
        PresetOption("masque", "MASQUE"),
        PresetOption("wg", "WireGuard"),
        PresetOption("mim", "MASQUE×2"),
    )

    val aetherNat64 = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("off", "Выкл"),
        PresetOption("NL", "NL"),
        PresetOption("GB", "GB"),
        PresetOption("FI", "FI"),
        PresetOption("US", "US"),
    )

    val aetherScans = listOf(
        PresetOption("turbo", "Быстро"),
        PresetOption("balanced", "Обычно"),
        PresetOption("thorough", "Тщательно"),
    )

    fun normalizeAetherProtocol(key: String): String =
        aetherProtocols.firstOrNull { it.key == key.trim().lowercase() }?.key ?: "gool"

    fun normalizeAetherNat64(key: String): String {
        val clean = key.trim()
        if (clean.equals("auto", true) || clean.equals("off", true)) return clean.lowercase()
        val up = clean.uppercase()
        return if (up in setOf("NL", "GB", "FI", "US")) up else "auto"
    }

    fun normalizeAetherScan(key: String): String =
        aetherScans.firstOrNull { it.key == key.trim().lowercase() }?.key ?: "balanced"

    fun aetherProtocolLabel(key: String): String =
        aetherProtocols.firstOrNull { it.key == normalizeAetherProtocol(key) }?.label ?: "Gool"

    fun aetherNat64Label(key: String): String =
        aetherNat64.firstOrNull { it.key == normalizeAetherNat64(key) }?.label ?: "Авто"

    fun aetherScanLabel(key: String): String =
        aetherScans.firstOrNull { it.key == normalizeAetherScan(key) }?.label ?: "Обычно"

    val dnsPresets = listOf(PresetOption("auto", "Авто")) +
        DnsCatalog.selectableDns
            .filter { it.doh.isNotBlank() || it.plain.isNotEmpty() }
            .map { PresetOption(it.key, it.label) }

    val protonProtocols = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("awg31", "AWG 3.1"),
        PresetOption("awg30", "AWG 3.0"),
        PresetOption("awg20", "AWG 2.0"),
        PresetOption("awg15", "AWG 1.5"),
        PresetOption("wg", "WireGuard"),
    )

    fun normalizeProtonProtocol(key: String): String {
        val clean = key.trim().lowercase()
        return if (protonProtocols.any { it.key == clean }) clean else "auto"
    }

    fun protonProtocolLabel(key: String): String =
        protonProtocols.firstOrNull { it.key == normalizeProtonProtocol(key) }?.label ?: "Авто"


    val mozillaTransports = listOf(
        PresetOption("h2", "HTTP/2"),
        PresetOption("h3", "HTTP/3"),
        PresetOption("h1", "HTTP/1.1"),
    )

    val mozillaIpVersions = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("dual", "Dual"),
        PresetOption("ipv6_first", "IPv6"),
        PresetOption("ipv4", "IPv4"),
        PresetOption("ipv6", "IPv6 only"),
    )

    val mozillaHelloSplits = listOf(
        PresetOption("auto", "Авто"),
        PresetOption("off", "Выкл"),
        PresetOption("first-byte", "Первый байт"),
        PresetOption("sni", "SNI"),
        PresetOption("record", "Запись"),
    )

    val mozillaEchModes = listOf(
        PresetOption("on", "Авто"),
        PresetOption("require", "Обязательно"),
        PresetOption("off", "Выкл"),
    )

    val mozillaProxyTypes = listOf(
        PresetOption("", "Авто"),
        PresetOption("socks5", "SOCKS5"),
        PresetOption("http", "HTTP"),
    )

    fun normalizeMozillaTransport(key: String): String {
        val clean = key.trim().lowercase()
        return if (mozillaTransports.any { it.key == clean }) clean else "h2"
    }

    fun normalizeMozillaIpVersion(key: String): String {
        val clean = key.trim().lowercase()
        return if (mozillaIpVersions.any { it.key == clean }) clean else "auto"
    }

    fun normalizeMozillaHelloSplit(key: String): String {
        val clean = key.trim().lowercase()
        return if (clean == "auto") "auto" else if (mozillaHelloSplits.any { it.key == clean }) clean else "auto"
    }

    fun normalizeMozillaEch(key: String): String {
        val clean = key.trim().lowercase()
        return if (mozillaEchModes.any { it.key == clean }) clean else "on"
    }

    fun normalizeMozillaProxyType(key: String): String {
        val clean = key.trim().lowercase()
        return if (clean == "socks5" || clean == "http") clean else ""
    }

    fun mozillaTransportLabel(key: String): String =
        mozillaTransports.firstOrNull { it.key == normalizeMozillaTransport(key) }?.label ?: "HTTP/2"

    fun endpointFor(settings: dev.framecraft.app.data.AppSettings): String = when (settings.warpEndpointPreset) {
        "custom" -> settings.customWarpEndpoint.trim()
        "auto" -> ""
        else -> endpoints.firstOrNull { it.key == settings.warpEndpointPreset }?.endpoint.orEmpty()
    }

    fun directEndpointFor(
        settings: dev.framecraft.app.data.AppSettings,
        extraEndpoints: List<String> = emptyList(),
    ): String = endpointFor(settings).ifBlank {
        extraEndpoints.firstOrNull { WarpEndpoints.valid(it) } ?: verifiedEndpoints.random()
    }

    fun junkFor(key: String): AwgJunk = when (key) {
        "light" -> AwgJunk(4, 40, 70)
        "medium" -> AwgJunk(5, 100, 200)
        "strong" -> AwgJunk(6, 50, 220)
        "aggressive" -> AwgJunk(8, 24, 88)
        "off" -> AwgJunk(0, 0, 0)
        else -> AwgJunk(3, 40, 90)
    }

    private const val QUIC_PAD = "43424140"

    private fun compactQuic(): String =
        "<b 0xc000000001><b 0x08><r 8><b 0x08><r 8><b 0x004046><b 0x" +
            QUIC_PAD.repeat(17) + "4342>"

    private fun dnsDecoy(): String =
        "<b 0x5a><r 1><b 0x01000001000000000000><b 0x0a636c6f7564666c61726503636f6d00><b 0x00010001>"

    private fun stunDecoy(): String =
        "<b 0x000100082112a442><r 12><b 0x8022000446434654>"

    fun i1For(key: String): String = when (key) {
        "compact" -> compactQuic()
        "full" -> "<b 0xc000000001><b 0x08><r 8><b 0x08><r 8><b 0x004496><r 1024><r 150>"
        "dynamic" -> "<b 0xd06b3343cf><b 0x08><r 8><b 0x08><r 8><b 0x0040ae><r 174>"
        "dual-dns" -> dnsDecoy()
        "dual-quic" -> stunDecoy()
        else -> ""
    }

    fun i2For(key: String): String = when (key) {
        "dual-dns" -> stunDecoy()
        "dual-quic" -> compactQuic()
        else -> ""
    }

    fun dnsUrlFor(key: String): String = DnsCatalog.dohFor(key)

    fun dnsServersFor(key: String): List<String> = DnsCatalog.serversFor(key)
}
