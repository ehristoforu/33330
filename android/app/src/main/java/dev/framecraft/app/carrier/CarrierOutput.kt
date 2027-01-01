package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal object CarrierOutput {
    private val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val msgField = Regex("(?i)\\bmsg=\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val fatal = Regex(
        "(?i)(unable to authenticate|no supported methods remain|unsupported transport|" +
            "invalid configuration|tunnel domain required|DNS tunnel:|listener must be IPv4 loopback|" +
            "authenticated bridge required|cannot open the local listener|CottenDNS: |MasterDNS: |Soar: )",
    )
    private val error = Regex(
        "(?i)(error|err|failed|fail|fatal|timeout|timed out|not ready|refused|denied|stopped|" +
            "invalid|unsupported|cannot|unable|no such|wrong|not found|too short|required|exceeded|" +
            "unreachable|closed|deadline|session could not|ошибка|не удалось|не запустился|неверн|таймаут|отмен)",
    )
    private val tagPrefix = Regex("^\\[[^]]+]\\s*")
    private val dnsPrefix = Regex("^(CottenDNS|MasterDNS|Soar):\\s*")
    private val attemptPrefix = Regex("^tunnel not ready \\(attempt \\d+\\):\\s*")
    private val socketPrefix = Regex("^socket: ")

    fun clean(line: String): String = ansi.replace(line, "").trim()

    fun isError(line: String): Boolean = error.containsMatchIn(clean(line))

    fun isFatal(line: String): Boolean = fatal.containsMatchIn(clean(line))

    fun readable(line: String): String {
        val cleaned = clean(line)
        val msg = msgField.find(cleaned)?.groupValues?.get(1)
        var text = msg ?: cleaned
        if (msg == null) {
            text = tagPrefix.replace(text, "")
            text = dnsPrefix.replace(text, "")
            text = text.substringAfter("DNS tunnel: ", text)
            text = attemptPrefix.replace(text, "")
            text = socketPrefix.replace(text, "")
        }
        return text.replace(Regex("\\s+"), " ").trim().take(180)
    }

    fun timeoutReason(timeoutMs: Long): String {
        val seconds = ((timeoutMs + 999L) / 1000L).coerceAtLeast(1L)
        return UiText.get(R.string.ui_kanal_ne_otvetil_za_s, seconds)
    }
}
