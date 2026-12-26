package dev.framecraft.app.xray

object XrayLogRedactor {
    private val linkPattern = Regex(
        """(?i)\b(vless|vmess|trojan|ss|ssr|hysteria2?|hy2|tuic|anytls|shadowtls|wireguard|wg|socks5?|https?)://[^\s"'<>]+""",
    )
    private val uuidPattern = Regex(
        """(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b""",
    )
    private val keyPattern = Regex(
        """(?i)\b(password|passwd|uuid|pbk|public[_-]?key|private[_-]?key|short[_-]?id|sid|token|secret|encryption|obfs-password|auth_str)\s*[=:]\s*[^\s,;&"'}\]]+""",
    )
    private val configDumpPattern = Regex("""(?i)"(protocol|outbounds|streamSettings|settings|server_port|private_key)"\s*:""")
    private val base64SecretPattern = Regex("""(?i)\b(?:mlkem768x25519plus)[^\s"']+""")

    fun redact(raw: String): String {
        var text = raw.replace("\r", " ").replace("\n", " ").trim()
        text = linkPattern.replace(text, "$1=***")
        text = uuidPattern.replace(text, "***")
        text = keyPattern.replace(text, "$1=***")
        text = base64SecretPattern.replace(text, "***")
        return if (text.length > 240) text.take(240) + "…" else text
    }

    fun safeEngineLine(line: String): String? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("XRAY_BALANCER|") || trimmed.startsWith("XRAY_CORE|") || trimmed.startsWith("XRAY|")) return null
        if (configDumpPattern.containsMatchIn(trimmed)) return null
        val redacted = redact(trimmed)
        return redacted.takeIf { it.isNotEmpty() }
    }
}
