package dev.framecraft.app.base

data class StrategyValidation(
    val ok: Boolean,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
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
        "--rst", "--wait-send", "--drop-quic", "--quic-upgrade", "--quic-rand",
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
                        name in longFlagOptions -> {
                            if (eq >= 0) errors += "$name не принимает значение"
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
        return StrategyValidation(errors.isEmpty(), errors, warnings)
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
