package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        ModeOption(BASE, UiText.get(R.string.ui_bazovyy), UiText.get(R.string.ui_lokalnyy_dvizhok_so_strategiyami)),
        ModeOption(AUTO, UiText.get(R.string.ui_avto), UiText.get(R.string.ui_vyberet_rabochiy_rezhim_po_proverke_kanalov)),
        ModeOption(HYBRID, UiText.get(R.string.ui_gibrid), UiText.get(R.string.ui_bazovyy_srazu_warp_v_fone_dlya_vybrannyh_serviso)),
        ModeOption(AUTOWARP, "WARP", UiText.get(R.string.ui_avtonomnyy_warp_klyuch_i_tochka_vhoda_podbirayut)),
        ModeOption(MASQUE, "MASQUE", UiText.get(R.string.ui_warp_poverh_http_3_ili_http_2)),
        ModeOption(AETHER, "Aether", UiText.get(R.string.ui_warp_cherez_aether_s_vyborom_strany_vyhoda)),
        ModeOption(PROTON, "Proton", UiText.get(R.string.ui_besplatnye_servery_proton_na_24_chasa)),
        ModeOption(MOZILLA, "Guardian", UiText.get(R.string.ui_besplatnye_servery_guardian_po_akkauntu)),
        ModeOption(PSIPHON, "Psiphon", UiText.get(R.string.ui_publichnye_servery_psiphon_s_avtopodborom)),
        ModeOption(LANTERN, "Lantern", UiText.get(R.string.ui_publichnye_servery_lantern_s_avto_vyborom)),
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
        EndpointOption("auto", UiText.get(R.string.ui_avto_cloudflare), ""),
        EndpointOption("engage", "Cloudflare · 192.1:500", "162.159.192.1:500"),
        EndpointOption("anycast-1", "Cloudflare · 192.2:1014", "162.159.192.2:1014"),
        EndpointOption("anycast-2", "Cloudflare · 96.1:4500", "188.114.96.1:4500"),
        EndpointOption("anycast-3", "Cloudflare · 193.2:908", "162.159.193.2:908"),
        EndpointOption("custom", UiText.get(R.string.ui_svoy_adres), ""),
    )

    val junkPresets = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("light", UiText.get(R.string.ui_legkaya)),
        PresetOption("medium", UiText.get(R.string.ui_srednyaya)),
        PresetOption("strong", UiText.get(R.string.ui_silnaya)),
        PresetOption("aggressive", UiText.get(R.string.ui_maksimalnaya)),
        PresetOption("off", UiText.get(R.string.ui_vykl_d04c64)),
    )

    val i1Presets = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("off", UiText.get(R.string.ui_vykl_d04c64)),
        PresetOption("compact", UiText.get(R.string.ui_kompaktnyy_quic)),
        PresetOption("full", UiText.get(R.string.ui_polnyy_quic)),
        PresetOption("dynamic", UiText.get(R.string.ui_dinamicheskiy)),
        PresetOption("dual-dns", UiText.get(R.string.ui_dvoynoy_dns_stun)),
        PresetOption("dual-quic", "STUN + QUIC"),
    )

    val masqueTransports = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto_h3_h2)),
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
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("off", UiText.get(R.string.ui_vykl_d04c64)),
        PresetOption("NL", "NL"),
        PresetOption("GB", "GB"),
        PresetOption("FI", "FI"),
        PresetOption("US", "US"),
    )

    val aetherScans = listOf(
        PresetOption("turbo", UiText.get(R.string.ui_bystro)),
        PresetOption("balanced", UiText.get(R.string.ui_obychno)),
        PresetOption("thorough", UiText.get(R.string.ui_tschatelno)),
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
        aetherNat64.firstOrNull { it.key == normalizeAetherNat64(key) }?.label ?: UiText.get(R.string.ui_avto)

    fun aetherScanLabel(key: String): String =
        aetherScans.firstOrNull { it.key == normalizeAetherScan(key) }?.label ?: UiText.get(R.string.ui_obychno)

    val dnsPresets = listOf(PresetOption("auto", UiText.get(R.string.ui_avto))) +
        DnsCatalog.selectableDns
            .filter { it.doh.isNotBlank() || it.plain.isNotEmpty() }
            .map { PresetOption(it.key, it.label) }

    val protonProtocols = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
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
        protonProtocols.firstOrNull { it.key == normalizeProtonProtocol(key) }?.label ?: UiText.get(R.string.ui_avto)


    val mozillaTransports = listOf(
        PresetOption("h2", "HTTP/2"),
        PresetOption("h3", "HTTP/3"),
        PresetOption("h1", "HTTP/1.1"),
    )

    val mozillaIpVersions = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("dual", "Dual"),
        PresetOption("ipv6_first", "IPv6"),
        PresetOption("ipv4", "IPv4"),
        PresetOption("ipv6", "IPv6 only"),
    )

    val mozillaHelloSplits = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("off", UiText.get(R.string.ui_vykl_d04c64)),
        PresetOption("first-byte", UiText.get(R.string.ui_pervyy_bayt)),
        PresetOption("sni", "SNI"),
        PresetOption("record", UiText.get(R.string.ui_zapis)),
    )

    val mozillaEchModes = listOf(
        PresetOption("on", UiText.get(R.string.ui_avto)),
        PresetOption("require", UiText.get(R.string.ui_obyazatelno)),
        PresetOption("off", UiText.get(R.string.ui_vykl_d04c64)),
    )

    val mozillaProxyTypes = listOf(
        PresetOption("", UiText.get(R.string.ui_avto)),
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
