package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.util.Locale

object PsiphonCatalog {
    const val AUTO = "auto"
    const val CDN = "cdn"
    const val DIRECT = "direct"
    const val INPROXY = "inproxy"

    const val DNS_RUSSIA = "russia"
    const val DNS_PUBLIC = "public"
    const val DNS_OFF = "off"
    const val DNS_CUSTOM = "custom"

    const val REGION_AUTO = "auto"
    const val DEVICE_REGION_AUTO = "auto"

    val modes = listOf(
        PresetOption(AUTO, UiText.get(R.string.ui_avto)),
        PresetOption(CDN, "CDN"),
        PresetOption(DIRECT, UiText.get(R.string.ui_napryamuyu_cdf01a)),
        PresetOption(INPROXY, "In-proxy"),
    )

    val regions = listOf(
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("RU", "RU"),
        PresetOption("DE", "DE"),
        PresetOption("NL", "NL"),
        PresetOption("US", "US"),
        PresetOption("GB", "GB"),
        PresetOption("FI", "FI"),
        PresetOption("SE", "SE"),
        PresetOption("TR", "TR"),
        PresetOption("KZ", "KZ"),
        PresetOption("FR", "FR"),
        PresetOption("PL", "PL"),
    )

    val deviceRegions = listOf(
        PresetOption("RU", "RU"),
        PresetOption("auto", UiText.get(R.string.ui_avto)),
        PresetOption("IR", "IR"),
        PresetOption("CN", "CN"),
        PresetOption("US", "US"),
        PresetOption("DE", "DE"),
    )

    val dnsPresets = listOf(
        PresetOption(DNS_RUSSIA, UiText.get(R.string.ui_rossiya)),
        PresetOption(DNS_PUBLIC, UiText.get(R.string.ui_publichnye)),
        PresetOption(DNS_OFF, UiText.get(R.string.ui_vykl_d04c64)),
        PresetOption(DNS_CUSTOM, UiText.get(R.string.ui_svoy)),
    )

    val russiaDns = listOf(
        "77.88.8.8:53",
        "77.88.8.1:53",
        "83.220.169.155:53",
        "94.140.14.14:53",
        "208.67.222.222:5353",
        "9.9.9.9:9953",
        "208.67.220.220:5353",
    )

    val publicDns = listOf(
        "208.67.222.222:5353",
        "9.9.9.9:9953",
        "208.67.220.220:5353",
    )

    val frontedProtocols = listOf(
        "FRONTED-MEEK-OSSH",
        "FRONTED-MEEK-HTTP-OSSH",
        "FRONTED-MEEK-QUIC-OSSH",
    )

    val cdnProtocols = listOf(
        "FRONTED-MEEK-CDN-OSSH",
        "FRONTED-MEEK-CDN-HTTP-OSSH",
        "FRONTED-MEEK-CDN-QUIC-OSSH",
    )

    val directProtocols = listOf(
        "QUIC-OSSH",
        "TLS-OSSH",
        "UNFRONTED-MEEK-HTTPS-OSSH",
        "UNFRONTED-MEEK-OSSH",
        "SHADOWSOCKS-OSSH",
        "CONJURE-OSSH",
        "OSSH",
        "SSH",
    )

    val chainableProtocols = listOf(
        "FRONTED-MEEK-OSSH",
        "FRONTED-MEEK-HTTP-OSSH",
        "FRONTED-MEEK-CDN-OSSH",
        "FRONTED-MEEK-CDN-HTTP-OSSH",
        "FRONTED-MEEK-CDN-QUIC-OSSH",
        "TLS-OSSH",
        "UNFRONTED-MEEK-HTTPS-OSSH",
        "UNFRONTED-MEEK-OSSH",
        "SHADOWSOCKS-OSSH",
        "OSSH",
        "SSH",
    )

    val cdnEdgeIps = listOf(
        "23.215.0.206", "23.215.0.203", "23.212.250.91", "23.212.250.78",
        "23.12.147.13", "23.12.147.29", "23.73.207.8", "23.73.207.15",
        "92.123.102.43",
    )

    val cdnVerifyNames = listOf(
        "a248.e.akamai.net", "a.akamaized.net", "a.akamaized-staging.net",
        "a.akamaihd.net", "a.akamaihd-staging.net", "www.akamai.com",
    )

    fun normalizeMode(key: String): String {
        val clean = key.trim().lowercase(Locale.ROOT)
        return if (modes.any { it.key == clean }) clean else AUTO
    }

    fun normalizeDnsPreset(key: String): String {
        val clean = key.trim().lowercase(Locale.ROOT)
        return if (dnsPresets.any { it.key == clean }) clean else DNS_RUSSIA
    }

    fun normalizeRegion(key: String): String {
        val clean = key.trim().uppercase(Locale.ROOT)
        if (clean.isEmpty() || clean == "AUTO") return REGION_AUTO
        return if (clean.length == 2 && clean.all { it in 'A'..'Z' }) clean else REGION_AUTO
    }

    fun normalizeDeviceRegion(key: String): String {
        val clean = key.trim().uppercase(Locale.ROOT)
        if (clean == "AUTO" || clean.isEmpty()) return DEVICE_REGION_AUTO
        return if (clean.length == 2 && clean.all { it in 'A'..'Z' }) clean else "RU"
    }

    fun dnsServersFor(settings: dev.framecraft.app.data.AppSettings): List<String> = when (normalizeDnsPreset(settings.psiphonDnsPreset)) {
        DNS_RUSSIA -> russiaDns
        DNS_PUBLIC -> publicDns
        DNS_CUSTOM -> parseDnsList(settings.psiphonDnsCustom)
        else -> emptyList()
    }

    fun parseDnsList(raw: String): List<String> {
        val seen = HashSet<String>()
        return raw.split("[\\s,;]+".toRegex())
            .map { it.trim() }
            .filter { it.isNotEmpty() && validServer(it) }
            .map { if (it.contains(':')) it else "$it:53" }
            .filter { seen.add(it) }
            .take(8)
    }

    fun validServer(value: String): Boolean {
        val clean = value.substringBefore(':')
        if (clean.isEmpty()) return false
        val port = value.substringAfter(':', "53")
        if (port.toIntOrNull()?.let { it in 1..65535 } != true) return false
        if (isIpv4(clean)) return true
        return validHostname(clean)
    }

    fun parseCdnIps(raw: String): List<String> {
        val seen = HashSet<String>()
        return raw.split("[\\s,;]+".toRegex())
            .map { it.trim() }
            .filter { it.isNotEmpty() && (isIpv4(it) || isIpv4Cidr(it)) }
            .filter { seen.add(it) }
            .take(32)
    }

    fun parseCdnSni(raw: String): List<String> {
        val seen = HashSet<String>()
        return raw.split("[\\s,;]+".toRegex())
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && validHostname(it) }
            .filter { seen.add(it) }
            .take(8)
    }

    fun isIpv4(value: String): Boolean {
        val parts = value.split(".", limit = 4)
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    fun isIpv4Cidr(value: String): Boolean {
        val slash = value.indexOf('/')
        if (slash <= 0) return false
        val bits = value.substring(slash + 1)
        return isIpv4(value.substring(0, slash)) && bits.isNotEmpty() && bits.length <= 2 &&
            bits.all { it.isDigit() } && bits.toIntOrNull()?.let { it in 0..32 } == true
    }

    fun validHostname(value: String): Boolean {
        if (value.isEmpty() || value.length > 253) return false
        return value.split(".").all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.all { it.isLetterOrDigit() || it == '-' } &&
                !label.startsWith('-') && !label.endsWith('-')
        }
    }
}
