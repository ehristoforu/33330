package dev.framecraft.app.base

data class StrategyValidation(
    val ok: Boolean,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
    val normalizedArgs: String = "",
    val groupCount: Int = 1,
    val hasFake: Boolean = false,
    val hasOob: Boolean = false,
    val hasTlsRec: Boolean = false,
    val hasAnti16kb: Boolean = false,
    val hasDropSack: Boolean = false,
    val hasHostFilter: Boolean = false,
    val hasCircular: Boolean = false,
)

object StrategyValidator {
    internal val longValueOptions = setOf(
        "--ip", "--port", "--max-conn", "--buf-size", "--debug", "--def-ttl",
        "--tcp-timeout", "--tls-timeout", "--cache-ttl", "--cache-file", "--proto",
        "--conn-ip", "--copy", "--await-int", "--protect-path", "--cache-merge", "--pidfile",
        "--hosts", "--ipset", "--pf", "--round", "--split", "--multisplit",
        "--disorder", "--multidisorder", "--oob", "--disoob", "--fake",
        "--hostfakesplit", "--fake-sni", "--fake-host", "--ttl", "--fake-offset",
        "--fake-data", "--fake-tls-mod", "--tls-mod", "--oob-data", "--mod-http",
        "--tlsrec", "--tlsminor", "--tls-minor", "--udp-fake",
        "--auto", "--new", "--auto-mode", "--connect-to", "--comment", "--disorder-ttl",
        "--rcvbuf", "--mss", "--tiny-mss", "--wssize", "--anti-16kb", "--udp-pad",
        "--udp-ttl", "--fake-data2", "--udp-fake2", "--autottl", "--host-cache-file",
        "--tls-pad", "--udp-redirect", "--circular-cfg", "--payload", "--pf",
    )

    internal val longFlagOptions = setOf(
        "--no-domain", "--no-ipv6", "--no-udp", "--no-tlsrec", "--help", "--version", "--chameleon",
        "--transparent", "--tfo", "--md5sig", "--drop-sack", "--no-drop-sack",
        "--rst", "--wait-send", "--drop-quic", "--quic-upgrade", "--quic-rand", "--hrr",
        "--host-cache", "--no-host-cache", "--circular", "--methodeol", "--daemon",
    )

    internal val optionalValueOptions = setOf(
        "--split", "--multisplit", "--disorder", "--multidisorder", "--oob",
        "--disoob", "--fake", "--tlsrec", "--hostfakesplit", "--fake-offset",
        "--udp-fake", "--autottl", "--wssize", "--anti-16kb", "--mss", "--tiny-mss",
        "--circular-cfg", "--auto", "--new",
    )

    internal val posValueOptions = setOf(
        "--split", "--multisplit", "--disorder", "--multidisorder", "--oob",
        "--disoob", "--fake", "--tlsrec", "--fake-offset",
    )

    internal val shortValueOptions = setOf(
        'i', 'p', 'c', 'b', 'T', 'W', 'u', 'K', 'H', 'j', 'V', 'R', 's', 'd',
        'o', 'q', 'f', 'n', 't', 'O', 'l', 'Q', 'e', 'M', 'r', 'm', 'a', 'g',
        'A', 'L', 'B', 'y', 'C', 'x', 'I', 'P', 'z', 'w',
    )

    internal val shortFlagOptions = setOf('S', 'N', 'U', 'X', 'F', 'E', 'Y', '0', 'D', 'h', 'v', 'Z')

    internal val warningValueOptions = setOf(
        "--fake-tls", "--fake-http", "--fake-data", "--fake-data-external",
        "--fake-tls-blob", "--fake-http-blob",
        "--badsum", "--badseq", "--seqovl", "--tcp-ts", "--ip-id", "--ip-id-seq",
        "--repeats", "--dup", "--dup-ttl", "--dpi-desync-fooling",
        "--filter-tcp", "--filter-udp", "--filter-l7", "--wf-tcp", "--wf-udp",
    )

    fun validate(args: String): StrategyValidation = validateTokens(BaseStrategies.splitArgs(args))

    fun validateTokens(rawTokens: List<String>): StrategyValidation {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        val tokens = rawTokens.filter { it.isNotBlank() }
        if (tokens.isEmpty()) {
            return StrategyValidation(false, listOf("Укажите аргументы стратегии"))
        }
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token == "desync" || token == "ciadpi" -> i++
                token.startsWith("--") -> {
                    val eq = token.indexOf('=')
                    val name = if (eq >= 0) token.substring(0, eq) else token
                    when {
                        name in warningValueOptions -> {
                            if (eq < 0 && i + 1 < tokens.size && !tokens[i + 1].startsWith("-")) {
                                i++
                            }
                            addWarning(warnings, warningForLong(name))
                            i++
                        }
                        name in longFlagOptions -> {
                            if (eq >= 0) errors += "$name не принимает значение"
                            if (name == "--md5sig") addWarning(warnings, "-S / --md5sig требует root/raw sockets; используйте --autottl или --wssize -Y")
                            i++
                        }
                        name in longValueOptions -> {
                            val inline = if (eq >= 0) token.substring(eq + 1) else null
                            if (name in optionalValueOptions) {
                                if (inline != null) {
                                    if (inline.isNotBlank()) validateValue(name, inline, errors)
                                    i++
                                } else if (i + 1 < tokens.size && takesOptionalValue(name, tokens[i + 1])) {
                                    validateValue(name, tokens[i + 1], errors)
                                    i += 2
                                } else {
                                    i++
                                }
                            } else if (inline != null) {
                                if (inline.isBlank()) errors += "$name: пустое значение"
                                validateValue(name, inline, errors)
                                i++
                            } else if (i + 1 >= tokens.size) {
                                errors += "$name: нет значения"
                                i++
                            } else {
                                validateValue(name, tokens[i + 1], errors)
                                i += 2
                            }
                        }
                        else -> {
                            errors += "Неизвестный флаг $name"
                            i++
                        }
                    }
                }
                token.startsWith("-") && token.length >= 2 -> {
                    val ch = token[1]
                    when {
                        ch in shortValueOptions -> {
                            if (token.length > 2) {
                                i++
                            } else if (i + 1 >= tokens.size) {
                                errors += "-$ch: нет значения"
                                i++
                            } else {
                                i += 2
                            }
                        }
                        ch in shortFlagOptions -> {
                            if (token.length > 2) errors += "Флаг -$ch нельзя объединять"
                            if (ch == 'S') addWarning(warnings, "-S (--md5sig) требует root/raw sockets; используйте --autottl или --wssize -Y")
                            i++
                        }
                        else -> {
                            errors += "Неизвестный флаг -$ch"
                            i++
                        }
                    }
                }
                else -> {
                    errors += "Лишний аргумент: $token"
                    i++
                }
            }
        }
        if (tokens.any { it == "-K" || it == "--proto" }) warnings += "Проверьте параметры протокола"
        val normalized = tokens.filterNot { it == "desync" || it == "ciadpi" }.joinToString(" ")
        val groups = tokens.count { token ->
            (token.startsWith("-") && !token.startsWith("--") && token.length >= 2 && token[1] == 'A') ||
                token == "--auto" || token.startsWith("--auto=") ||
                token == "--new" || token.startsWith("--new=")
        }
        val hasCircular = tokens.any { it == "--circular" }
        if (hasCircular && tokens.any { it.startsWith("-L") && it.contains('s') }) {
            addWarning(warnings, "--circular конфликтует с -Ls; -Ls игнорируется")
        }
        val firstGroupTokens = tokens.takeWhile { token -> !isGroupSeparator(token) }
        if (firstGroupTokens.any { token -> isOobToken(token) }) {
            addWarning(warnings, "OOB/DisOOB в первой группе может вызывать SYN-бан на Ростелеком AS12389")
        }
        val hasAnti16kb = tokens.any { it == "--wssize" || it.startsWith("--wssize=") || it == "--anti-16kb" || it.startsWith("--anti-16kb=") || (it.startsWith("-W") && !it.contains('.')) }
        val hasFake = tokens.any { token ->
            token == "--chameleon" || token == "--hostfakesplit" || token.startsWith("--hostfakesplit=") ||
                token.startsWith("--fake") ||
                (token.startsWith("-f") && !token.startsWith("--"))
        }
        val hasOob = tokens.any { token ->
            token == "--oob" || token == "--disoob" || token.startsWith("--oob=") || token.startsWith("--disoob=") ||
                ((token.startsWith("-o") || token.startsWith("-q")) && !token.startsWith("--"))
        }
        val hasTlsRec = tokens.any { token ->
            token == "--tlsrec" || token.startsWith("--tlsrec=") || (token.startsWith("-r") && !token.startsWith("--"))
        }
        val hasDropSack = tokens.any { it == "-Y" || it == "--drop-sack" }
        val hasHostFilter = tokens.any { it == "-H" || it.startsWith("-H") && !it.startsWith("--") || it == "--hosts" || it.startsWith("--hosts=") }
        return StrategyValidation(
            ok = errors.isEmpty(),
            errors = errors,
            warnings = warnings,
            normalizedArgs = normalized,
            groupCount = (groups + 1).coerceAtLeast(1),
            hasFake = hasFake,
            hasOob = hasOob,
            hasTlsRec = hasTlsRec,
            hasAnti16kb = hasAnti16kb,
            hasDropSack = hasDropSack,
            hasHostFilter = hasHostFilter,
            hasCircular = hasCircular,
        )
    }

    private fun isGroupSeparator(token: String): Boolean =
        (token.startsWith("-") && !token.startsWith("--") && token.length >= 2 && token[1] == 'A') ||
            token == "--auto" || token.startsWith("--auto=") ||
            token == "--new" || token.startsWith("--new=")

    private fun isOobToken(token: String): Boolean =
        token == "--oob" || token == "--disoob" || token.startsWith("--oob=") || token.startsWith("--disoob=") ||
            ((token.startsWith("-o") || token.startsWith("-q")) && !token.startsWith("--"))

    private fun addWarning(warnings: MutableList<String>, message: String) {
        if (message.isNotBlank() && message !in warnings) warnings += message
    }

    private fun warningForLong(name: String): String = when (name) {
        "--fake-tls", "--fake-http", "--fake-data", "--fake-data-external", "--fake-tls-blob", "--fake-http-blob" ->
            "$name: внешний blob заменён синтезированным TLS/HTTP-шаблоном"
        "--filter-tcp", "--filter-udp", "--filter-l7", "--wf-tcp", "--wf-udp" ->
            "$name требует root/raw sockets; используйте -V443 / -Kt / -Kq"
        "--dpi-desync-fooling" ->
            "$name требует root/raw sockets; используйте --wssize 1024:2097152 -Y --tlsrec 1+s или --autottl"
        else -> "$name требует root/raw sockets и пропущен"
    }

    fun supportedTokens(rawTokens: List<String>): List<String> {
        val out = ArrayList<String>()
        val tokens = rawTokens.filter { it.isNotBlank() }
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token == "desync" || token == "ciadpi" -> i++
                token.startsWith("--") -> {
                    val eq = token.indexOf('=')
                    val name = if (eq >= 0) token.substring(0, eq) else token
                    when {
                        name in warningValueOptions -> {
                            out += token
                            if (eq < 0 && i + 1 < tokens.size && !tokens[i + 1].startsWith("-")) {
                                out += tokens[i + 1]
                                i += 2
                            } else {
                                i++
                            }
                        }
                        name in longFlagOptions -> {
                            if (eq < 0) out += token
                            i++
                        }
                        name in longValueOptions -> {
                            if (eq >= 0) {
                                out += token
                                i++
                            } else if (name in optionalValueOptions) {
                                if (i + 1 < tokens.size && takesOptionalValue(name, tokens[i + 1])) {
                                    out += token
                                    out += tokens[i + 1]
                                    i += 2
                                } else {
                                    out += token
                                    i++
                                }
                            } else if (i + 1 < tokens.size) {
                                out += token
                                out += tokens[i + 1]
                                i += 2
                            } else {
                                i++
                            }
                        }
                        else -> i++
                    }
                }
                token.startsWith("-") && token.length >= 2 -> {
                    val ch = token[1]
                    when {
                        ch in shortValueOptions -> {
                            out += token
                            if (token.length == 2 && i + 1 < tokens.size) {
                                out += tokens[i + 1]
                                i += 2
                            } else {
                                i++
                            }
                        }
                        ch in shortFlagOptions && token.length == 2 -> {
                            out += token
                            i++
                        }
                        else -> i++
                    }
                }
                else -> i++
            }
        }
        return out
    }

    internal fun takesOptionalValue(name: String, next: String): Boolean {
        if (next.isBlank() || next.startsWith("-") && !isPosToken(next)) return false
        if (name in posValueOptions) return isPosToken(next)
        return !next.startsWith("--") && !(next.startsWith("-") && next.length > 1 && !next[1].isDigit())
    }

    internal fun isPosToken(raw: String): Boolean {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return false
        if (s[0].isDigit() || (s.length >= 2 && s[0] == '-' && s[1].isDigit())) return true
        return listOf("midsld", "endsld", "endhost", "sniext", "host").any {
            s == it || s.startsWith("$it+") || s.startsWith("$it-")
        }
    }

    internal fun validateValue(name: String, value: String, errors: MutableList<String>) {
        when (name) {
            "--mss" -> {
                val n = value.toIntOrNull()
                if (n == null || n !in 88..1460) errors += "--mss: ожидается 88..1460"
            }
            "--wssize", "--anti-16kb" -> {
                if (value.isNotBlank() && !Regex("^\\d+(?::\\d+)?$").matches(value)) {
                    errors += "$name: формат clamp[:restore]"
                }
            }
            "--circular-cfg" -> {
                if (!Regex("^\\d+(?::\\d+)?$").matches(value)) errors += "--circular-cfg: формат fails[:cooldown]"
            }
            "--tlsminor", "--tls-minor" -> {
                val n = value.toIntOrNull()
                if (n == null || n !in 0..4) errors += "$name: ожидается 0..4"
            }
            "--proto", "--payload" -> {
                if (value.isBlank()) errors += "$name: пустое значение"
            }
            "--rcvbuf" -> {
                val main = value.substringBefore(':').toLongOrNull()
                if (main == null || main !in 256..1048576) {
                    errors += "--rcvbuf: ожидается 256..1048576[:rest]"
                } else if (value.contains(':')) {
                    val rest = value.substringAfter(':').toLongOrNull()
                    if (rest == null || rest !in 0..4194304) errors += "--rcvbuf: неверный restore"
                }
            }
            "--tls-pad" -> {
                val n = value.toIntOrNull()
                if (n == null || n !in 1..15000) errors += "--tls-pad: ожидается 1..15000"
            }
            "--udp-redirect" -> {
                if (!value.contains('=')) errors += "--udp-redirect: формат from=to"
            }
            "--tlsrec", "--split", "--multisplit", "--disorder", "--multidisorder", "--oob", "--disoob", "--fake", "--fake-offset" -> {
                if (!isPosToken(value)) {
                    errors += "$name: ожидается позиция или якорь"
                }
            }
            "--autottl" -> {
                val m = Regex("""^\d{1,2}(?::\d{1,3}(?:-\d{1,3})?)?$""").matchEntire(value)
                if (m == null) errors += "--autottl: формат delta[:min[-max]]"
            }
        }
    }
}
