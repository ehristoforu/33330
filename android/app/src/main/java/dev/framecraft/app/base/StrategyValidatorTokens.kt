package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal fun validateStrategyTokens(rawTokens: List<String>): StrategyValidation {
    val errors = ArrayList<String>()
    val warnings = ArrayList<String>()
    val tokens = rawTokens.filter { it.isNotBlank() }
    if (tokens.isEmpty()) {
        return StrategyValidation(false, listOf(UiText.get(R.string.ui_ukazhite_argumenty_strategii)))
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
                    name in StrategyValidator.warningValueOptions -> {
                        if (eq < 0 && i + 1 < tokens.size && !tokens[i + 1].startsWith("-")) {
                            i++
                        }
                        addWarning(warnings, warningForLong(name))
                        i++
                    }
                    name in StrategyValidator.longFlagOptions -> {
                        if (eq >= 0) errors += UiText.get(R.string.ui_ne_prinimaet_znachenie, name)
                        if (name == "--md5sig") addWarning(warnings, UiText.get(R.string.ui_s_md5sig_trebuet_root_raw_sockets_ispolzuyte_aut))
                        i++
                    }
                    name in StrategyValidator.longValueOptions -> {
                        val inline = if (eq >= 0) token.substring(eq + 1) else null
                        if (name in StrategyValidator.optionalValueOptions) {
                            if (inline != null) {
                                if (inline.isNotBlank()) validateStrategyValue(name, inline, errors)
                                i++
                            } else if (i + 1 < tokens.size && takesStrategyOptionalValue(name, tokens[i + 1])) {
                                validateStrategyValue(name, tokens[i + 1], errors)
                                i += 2
                            } else {
                                i++
                            }
                        } else if (inline != null) {
                            if (inline.isBlank()) errors += UiText.get(R.string.ui_pustoe_znachenie, name)
                            validateStrategyValue(name, inline, errors)
                            i++
                        } else if (i + 1 >= tokens.size) {
                            errors += UiText.get(R.string.ui_net_znacheniya, name)
                            i++
                        } else {
                            validateStrategyValue(name, tokens[i + 1], errors)
                            i += 2
                        }
                    }
                    else -> {
                        errors += UiText.get(R.string.ui_neizvestnyy_flag, name)
                        i++
                    }
                }
            }
            token.startsWith("-") && token.length >= 2 -> {
                val ch = token[1]
                when {
                    ch in StrategyValidator.shortValueOptions -> {
                        if (token.length > 2) {
                            i++
                        } else if (i + 1 >= tokens.size) {
                            errors += UiText.get(R.string.ui_net_znacheniya_222321, ch)
                            i++
                        } else {
                            i += 2
                        }
                    }
                    ch in StrategyValidator.shortFlagOptions -> {
                        if (token.length > 2) errors += UiText.get(R.string.ui_flag_nelzya_obedinyat, ch)
                        if (ch == 'S') addWarning(warnings, UiText.get(R.string.ui_s_md5sig_trebuet_root_raw_sockets_ispolzuyte_aut_011a0e))
                        i++
                    }
                    else -> {
                        errors += UiText.get(R.string.ui_neizvestnyy_flag_2c5ff9, ch)
                        i++
                    }
                }
            }
            else -> {
                errors += UiText.get(R.string.ui_lishniy_argument, token)
                i++
            }
        }
    }
    if (tokens.any { it == "-K" || it == "--proto" }) warnings += UiText.get(R.string.ui_proverte_parametry_protokola)
    val normalized = tokens.filterNot { it == "desync" || it == "ciadpi" }.joinToString(" ")
    val groups = tokens.count { token ->
        (token.startsWith("-") && !token.startsWith("--") && token.length >= 2 && token[1] == 'A') ||
            token == "--auto" || token.startsWith("--auto=") ||
            token == "--new" || token.startsWith("--new=")
    }
    val hasCircular = tokens.any { it == "--circular" }
    if (hasCircular && tokens.any { it.startsWith("-L") && it.contains('s') }) {
        addWarning(warnings, UiText.get(R.string.ui_circular_konfliktuet_s_ls_ls_ignoriruetsya))
    }
    val firstGroupTokens = tokens.takeWhile { token -> !isGroupSeparator(token) }
    if (firstGroupTokens.any { token -> isOobToken(token) }) {
        addWarning(warnings, UiText.get(R.string.ui_oob_disoob_v_pervoy_gruppe_mozhet_vyzyvat_syn_ba))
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
        UiText.get(R.string.ui_vneshniy_blob_zamenen_sintezirovannym_tls_http_s, name)
    "--filter-tcp", "--filter-udp", "--filter-l7", "--wf-tcp", "--wf-udp" ->
        UiText.get(R.string.ui_trebuet_root_raw_sockets_ispolzuyte_v443_kt_kq, name)
    "--dpi-desync-fooling" ->
        UiText.get(R.string.ui_trebuet_root_raw_sockets_ispolzuyte_wssize_1024, name)
    else -> UiText.get(R.string.ui_trebuet_root_raw_sockets_i_propuschen, name)
}

internal fun supportedStrategyTokens(rawTokens: List<String>): List<String> {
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
                    name in StrategyValidator.warningValueOptions -> {
                        out += token
                        if (eq < 0 && i + 1 < tokens.size && !tokens[i + 1].startsWith("-")) {
                            out += tokens[i + 1]
                            i += 2
                        } else {
                            i++
                        }
                    }
                    name in StrategyValidator.longFlagOptions -> {
                        if (eq < 0) out += token
                        i++
                    }
                    name in StrategyValidator.longValueOptions -> {
                        if (eq >= 0) {
                            out += token
                            i++
                        } else if (name in StrategyValidator.optionalValueOptions) {
                            if (i + 1 < tokens.size && takesStrategyOptionalValue(name, tokens[i + 1])) {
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
                    ch in StrategyValidator.shortValueOptions -> {
                        out += token
                        if (token.length == 2 && i + 1 < tokens.size) {
                            out += tokens[i + 1]
                            i += 2
                        } else {
                            i++
                        }
                    }
                    ch in StrategyValidator.shortFlagOptions && token.length == 2 -> {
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
