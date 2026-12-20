package dev.framecraft.app.base

data class StrategyChip(val label: String, val value: String)
data class StrategyChipGroup(val title: String, val chips: List<StrategyChip>)
data class StrategyTemplate(val id: String, val name: String, val args: String, val description: String)

data class StrategyValidation(
    val ok: Boolean,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
)

object BaseStrategyBuilder {
    val groups = listOf(
        StrategyChipGroup(
            "Split",
            listOf(
                StrategyChip("SNI split", "-s1+s"),
                StrategyChip("Host split", "-s1+h"),
                StrategyChip("SNI +1", "-s2+sm"),
                StrategyChip("TLS record", "-r1+s"),
                StrategyChip("TLS pad", "--tls-pad 1400"),
            ),
        ),
        StrategyChipGroup(
            "Disorder",
            listOf(
                StrategyChip("Disorder 1", "-d1+s"),
                StrategyChip("Disorder 3", "-d3+s"),
                StrategyChip("OOB", "-o1+s"),
                StrategyChip("DisOOB", "-q1+s"),
                StrategyChip("Drop SACK", "-Y"),
            ),
        ),
        StrategyChipGroup(
            "Fake TLS",
            listOf(
                StrategyChip("Fake split", "-f-1"),
                StrategyChip("TTL 8", "-t8"),
                StrategyChip("Hostfake", "-Q hostfake"),
                StrategyChip("Orig CH", "-Q orig"),
                StrategyChip("AutoTTL", "--autottl 3:3-12"),
            ),
        ),
        StrategyChipGroup(
            "QUIC / UDP",
            listOf(
                StrategyChip("Drop QUIC", "--drop-quic"),
                StrategyChip("QUIC upgrade", "--quic-upgrade"),
                StrategyChip("QUIC rand", "--quic-rand"),
                StrategyChip("UDP fake", "-a2"),
                StrategyChip("UDP TTL 0", "--udp-ttl 0"),
            ),
        ),
        StrategyChipGroup(
            "Window / MSS",
            listOf(
                StrategyChip("wssize 16K", "--rcvbuf 16384:262144"),
                StrategyChip("wssize 32K", "--rcvbuf 32768:262144"),
                StrategyChip("MSS 1200", "--mss 1200"),
                StrategyChip("MSS 1360", "--mss 1360"),
                StrategyChip("SACK drop", "-Y"),
            ),
        ),
    )

    val templates = listOf(
        StrategyTemplate(
            "split-disorder",
            "TLS split + disorder",
            "-s1+s -d3+s --autottl 3:3-12",
            "Базовый профиль для TLS/YouTube.",
        ),
        StrategyTemplate(
            "fake-google",
            "Fake TLS Google",
            "-f-1 -t8 -Q hostfake --autottl 3:3-12",
            "Fake ClientHello и управляемый TTL.",
        ),
        StrategyTemplate(
            "tls-records",
            "Multi-record split",
            "-r1+s -r200+s -s1+s --mss 1200",
            "Нарезка длинного PQ-TLS ClientHello.",
        ),
        StrategyTemplate(
            "quic-fallback",
            "QUIC-фолбэк",
            "--drop-quic --quic-upgrade -Q hostfake --autottl 3:3-12",
            "Принудительный переход YouTube на TCP/TLS.",
        ),
        StrategyTemplate(
            "disorder-sack",
            "Disorder + drop SACK",
            "-d1+s -d3+s -Y --disorder-ttl 2",
            "Защита disorder-потока от SACK-эффектов.",
        ),
        StrategyTemplate(
            "pq-tls",
            "PQ-TLS 1.8 КБ",
            "--tls-pad 1400 -r1+s -r300+s --mss 1200 --rcvbuf 16384:262144",
            "Длинный ClientHello и окно 16 КБ.",
        ),
        StrategyTemplate(
            "youtube-chain",
            "YouTube chain",
            "-s1+s -d3+s -f-1 -t6 --autottl 3:3-12 --rcvbuf 32768:262144",
            "Комбинированная цепочка для видео.",
        ),
        StrategyTemplate(
            "oob-fallback",
            "OOB fallback",
            "-o1+s -q3+s --autottl 4:4-15",
            "OOB/disorder запасной вариант.",
        ),
        StrategyTemplate(
            "discord-udp",
            "Discord UDP + QUIC",
            "--drop-quic -a2 --udp-ttl 0 --quic-rand",
            "Discord и QUIC/UDP трафик.",
        ),
        StrategyTemplate(
            "mobile-universal",
            "Mobile universal",
            "-s1+h -d3+s --autottl 4:4-15 --rcvbuf 32768:262144",
            "Мобильные сети и несколько транспортов.",
        ),
    )

    private val longValueOptions = setOf(
        "--ip", "--port", "--max-conn", "--buf-size", "--debug", "--def-ttl",
        "--tcp-timeout", "--tls-timeout", "--cache-ttl", "--cache-file", "--proto",
        "--conn-ip", "--copy", "--await-int", "--protect-path", "--cache-merge", "--pidfile",
        "--hosts", "--ipset", "--pf", "--round", "--split", "--disorder", "--oob",
        "--disoob", "--fake", "--fake-sni", "--ttl", "--fake-offset", "--fake-data",
        "--fake-tls-mod", "--oob-data", "--mod-http", "--tlsrec", "--tlsminor",
        "--udp-fake", "--auto", "--auto-mode", "--connect-to", "--comment",
        "--disorder-ttl", "--rcvbuf", "--mss", "--udp-pad", "--udp-ttl",
        "--fake-data2", "--udp-fake2", "--autottl", "--host-cache-file",
        "--tls-pad", "--udp-redirect",
    )

    private val longFlagOptions = setOf(
        "--no-domain", "--no-ipv6", "--no-udp", "--help", "--version",
        "--transparent", "--tfo", "--md5sig", "--drop-sack", "--rst", "--wait-send",
        "--drop-quic", "--quic-upgrade", "--quic-rand", "--host-cache", "--daemon",
    )

    private val shortValueOptions = setOf(
        'i', 'p', 'c', 'b', 'T', 'W', 'u', 'K', 'H', 'j', 'V', 'R', 's', 'd',
        'o', 'q', 'f', 'n', 't', 'O', 'l', 'Q', 'e', 'M', 'r', 'm', 'a', 'g',
        'A', 'L', 'B', 'y', 'C', 'x', 'I', 'P', 'z', 'w',
    )

    private val shortFlagOptions = setOf('S', 'N', 'U', 'X', 'F', 'E', 'Y', '0', 'D', 'h', 'v', 'Z')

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
                            if (inline != null) {
                                if (inline.isBlank()) errors += "$name: пустое значение"
                                if (inline != null) validateValue(name, inline, errors)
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

    private fun validateValue(name: String, value: String, errors: MutableList<String>) {
        when (name) {
            "--mss" -> {
                val n = value.toIntOrNull()
                if (n == null || n !in 88..65535) errors += "--mss: ожидается 88..65535"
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
            "--autottl" -> {
                val m = Regex("""^\d{1,2}(?::\d{1,3}(?:-\d{1,3})?)?$""").matchEntire(value)
                if (m == null) errors += "--autottl: формат delta[:min[-max]]"
            }
            "--udp-redirect" -> {
                if (!value.contains('=')) errors += "--udp-redirect: формат from=to"
            }
            "--tlsrec", "--split", "--disorder", "--oob", "--disoob", "--fake" -> {
                if (!Regex("""^-?\d+.*$""").matches(value)) {
                    errors += "$name: позиция должна начинаться с числа"
                }
            }
        }
    }

    fun command(tokens: List<String>): String = sanitize(tokens).joinToString(" ")

    fun sanitize(tokens: List<String>): List<String> {
        val out = ArrayList<String>()
        tokens.forEach { t ->
            if (t.isNotBlank() && t != "desync" && t != "ciadpi") out += t
        }
        return out
    }

    fun templateToml(template: StrategyTemplate, existingIds: Set<String> = emptySet()): String {
        var id = template.id
        var suffix = 2
        while (id in existingIds) {
            id = "${template.id}-${suffix++}"
        }
        return BaseStrategies.formatToml(
            BaseStrategy(
                id = id,
                name = template.name,
                description = template.description,
                tags = listOf("custom"),
                protocol = "any",
                args = BaseStrategies.splitArgs(template.args),
                weight = 50,
            ),
        )
    }

    fun tomlFor(id: String, name: String, args: String): String? {
        val validation = validate(args)
        if (!validation.ok) return null
        val resolvedName = name.trim().ifBlank { id.trim() }
        val resolvedId = id.trim().ifBlank {
            resolvedName.lowercase().replace(Regex("[^a-z0-9а-яё]+"), "-").trim('-')
        }
        if (resolvedId.isBlank()) return null
        return BaseStrategies.formatToml(
            BaseStrategy(
                id = resolvedId,
                name = resolvedName,
                tags = listOf("custom"),
                protocol = "any",
                args = BaseStrategies.splitArgs(args),
            ),
        )
    }

    fun appendChip(current: String, chip: String): String {
        val original = BaseStrategies.splitArgs(current)
        val chipTokens = BaseStrategies.splitArgs(chip)
        val key = chipTokens.firstOrNull()?.let { optionKey(it) }.orEmpty()
        val kept = ArrayList<String>()
        var i = 0
        while (i < original.size) {
            val token = original[i]
            if (key.isNotEmpty() && optionKey(token) == key) {
                i += if (takesSeparateValue(token)) 2 else 1
                continue
            }
            kept += token
            i++
        }
        kept += chipTokens
        return kept.joinToString(" ")
    }

    private fun optionKey(token: String): String {
        if (token.startsWith("--")) return token.substringBefore('=')
        if (token.startsWith("-") && token.length >= 2) {
            val ch = token[1]
            return if (ch in shortFlagOptions) "-$ch" else "-$ch"
        }
        return token
    }

    private fun takesSeparateValue(token: String): Boolean {
        if (token.startsWith("--")) {
            return !token.contains('=') && token in longValueOptions
        }
        if (token.length == 2 && token[0] == '-') {
            return token[1] in shortValueOptions
        }
        return false
    }
}
