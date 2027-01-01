package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal fun normalizeLogKey(s: String): String = s
    .replace(Regex("""\b\d+(?:\.\d+){1,3}(?::\d+)?\b"""), "#")
    .replace(Regex("""\b(?:127\.0\.0\.1|localhost):\d+\b"""), "loopback:#")
    .replace(Regex("""\b\d+\b"""), "#")

internal fun sanitizeLog(s: String): String = s
    .replace(
        Regex("""(?i)(access_token|password|secretKey|secret|token|key_token|max_token|socks_pass|socks_user|turn-pass|s3-secret|access|secret_key|api[_-]?key)=([^\s&|]+)"""),
        "$1=***",
    )
    .replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]+"""), "$1***")
    .replace(Regex("""(?i)([?&](?:token|key|password|pass|secret)=)[^&\s]+"""), "$1***")

internal fun classifyLog(s: String): LogSeverity {
    val lower = s.lowercase()
    return when {
        s.startsWith("ERR|") || s.startsWith("[ERR]") || s.contains("FATAL") ||
            s.contains("DENIED:") || lower.contains(UiText.get(R.string.ui_oshibka_de6012)) || lower.contains("error") ||
            lower.contains("failed") || lower.contains(UiText.get(R.string.ui_otklonen)) || lower.contains(UiText.get(R.string.ui_otklonen_d70625)) ||
            lower.contains(UiText.get(R.string.ui_ne_udalos)) || lower.contains(UiText.get(R.string.ui_ne_zapustilsya)) -> LogSeverity.ERROR
        s.startsWith("CONF|") || s.startsWith("[OK]") || s.startsWith("WGCONF|") ||
            s.contains("connected ip=") || lower.contains(UiText.get(R.string.ui_gotov)) || lower.contains("ready") ||
            lower.contains(UiText.get(R.string.ui_podklyuchen_0e62f5)) || lower.contains(UiText.get(R.string.ui_podklyuchen_a34455)) || lower.contains(UiText.get(R.string.ui_uspeshno)) ||
            lower.contains(UiText.get(R.string.ui_zapuschen_6f442f)) -> LogSeverity.OK
        s.contains("WARN", ignoreCase = true) || lower.contains("timeout") ||
            lower.contains(UiText.get(R.string.ui_taymaut)) || lower.contains(UiText.get(R.string.ui_perepodklyuch)) || lower.contains("retry") ||
            lower.contains(UiText.get(R.string.ui_ne_otvechaet)) || lower.contains(UiText.get(R.string.ui_preduprezhd)) -> LogSeverity.WARN
        else -> LogSeverity.INFO
    }
}

internal fun classifyLogCategory(s: String): LogCategory {
    val trimmed = s.trim()
    val lower = trimmed.lowercase()
    val tag = Regex("""^\[([a-zA-Z0-9_\-]+)]""").find(trimmed)?.groupValues?.get(1)?.lowercase().orEmpty()
    val dnsTags = setOf("dnstt", "vaydns", "slipstream", "masterdns", "cottendns", "soar", "slipnet")
    val carrierTags = setOf(
        "openflux", "openfluxkey", "olcrtc", "csqtt", "mrtt", "qwdtt", "wdttplus", "freeturn",
        "s3bypass", "aivpn", "sstp", "tots", "jorey",
    )
    return when {
        tag == "probe" || trimmed.startsWith("PROBE|") -> LogCategory.PROBE
        tag == "dns" || tag in dnsTags || lower.contains(UiText.get(R.string.ui_dns_profil)) -> LogCategory.DNS
        tag == "tor" || lower.startsWith("[err] tor") -> LogCategory.TOR
        tag == "base" || tag == "mode" || lower.startsWith("[err] base") || lower.startsWith("[err] mode") -> LogCategory.BASE
        tag == "aether" || lower.startsWith("[err] aether") -> LogCategory.AETHER
        tag == "xray" || tag == "ray" || lower.startsWith("[err] xray") || lower.startsWith("[err] ray") -> LogCategory.XRAY
        tag == "tg" || tag == "tgproxy" || tag == "tgsource" -> LogCategory.TGPROXY
        tag == "scan" || tag == "scanner" -> LogCategory.SCAN
        tag == "speed" -> LogCategory.SPEED
        tag == "routing" || tag == "route" -> LogCategory.ROUTING
        tag == "carrier" || tag in carrierTags -> LogCategory.CARRIER
        tag == "net" || tag == "lifecycle" || tag == "killswitch" || tag == "network" -> LogCategory.NETWORK
        tag == "ok" || tag == "info" || tag == "err" || tag == "warn" || tag == "diag" ||
            trimmed.startsWith("STAGE|") || trimmed.startsWith("CONF|") || trimmed.startsWith("WGCONF|") ||
            trimmed.startsWith("VK_AUTH_REQUIRED|") -> LogCategory.CONNECTION
        trimmed.startsWith("ERR|") || trimmed.startsWith("DIAG|") || trimmed.startsWith("STAGE|") ||
            trimmed.startsWith("FATAL") -> LogCategory.CONNECTION
        else -> LogCategory.CORE
    }
}
