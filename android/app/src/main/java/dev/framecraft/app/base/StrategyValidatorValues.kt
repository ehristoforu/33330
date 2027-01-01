package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal fun takesStrategyOptionalValue(name: String, next: String): Boolean {
    if (next.isBlank() || next.startsWith("-") && !isStrategyPosToken(next)) return false
    if (name in StrategyValidator.posValueOptions) return isStrategyPosToken(next)
    return !next.startsWith("--") && !(next.startsWith("-") && next.length > 1 && !next[1].isDigit())
}

internal fun isStrategyPosToken(raw: String): Boolean {
    val s = raw.trim().lowercase()
    if (s.isEmpty()) return false
    if (s[0].isDigit() || (s.length >= 2 && s[0] == '-' && s[1].isDigit())) return true
    return listOf("midsld", "endsld", "endhost", "sniext", "host").any {
        s == it || s.startsWith("$it+") || s.startsWith("$it-")
    }
}

internal fun validateStrategyValue(name: String, value: String, errors: MutableList<String>) {
    when (name) {
        "--mss" -> {
            val n = value.toIntOrNull()
            if (n == null || n !in 88..1460) errors += UiText.get(R.string.ui_mss_ozhidaetsya_88_1460)
        }
        "--wssize", "--anti-16kb" -> {
            if (value.isNotBlank() && !Regex("^\\d+(?::\\d+)?$").matches(value)) {
                errors += UiText.get(R.string.ui_format_clamp_restore, name)
            }
        }
        "--circular-cfg" -> {
            if (!Regex("^\\d+(?::\\d+)?$").matches(value)) errors += UiText.get(R.string.ui_circular_cfg_format_fails_cooldown)
        }
        "--tlsminor", "--tls-minor" -> {
            val n = value.toIntOrNull()
            if (n == null || n !in 0..4) errors += UiText.get(R.string.ui_ozhidaetsya_0_4, name)
        }
        "--proto", "--payload" -> {
            if (value.isBlank()) errors += UiText.get(R.string.ui_pustoe_znachenie, name)
        }
        "--rcvbuf" -> {
            val main = value.substringBefore(':').toLongOrNull()
            if (main == null || main !in 256..1048576) {
                errors += UiText.get(R.string.ui_rcvbuf_ozhidaetsya_256_1048576_rest)
            } else if (value.contains(':')) {
                val rest = value.substringAfter(':').toLongOrNull()
                if (rest == null || rest !in 0..4194304) errors += UiText.get(R.string.ui_rcvbuf_nevernyy_restore)
            }
        }
        "--tls-pad" -> {
            val n = value.toIntOrNull()
            if (n == null || n !in 1..15000) errors += UiText.get(R.string.ui_tls_pad_ozhidaetsya_1_15000)
        }
        "--udp-redirect" -> {
            if (!value.contains('=')) errors += UiText.get(R.string.ui_udp_redirect_format_from_to)
        }
        "--tlsrec", "--split", "--multisplit", "--disorder", "--multidisorder", "--oob", "--disoob", "--fake", "--fake-offset" -> {
            if (!isStrategyPosToken(value)) {
                errors += UiText.get(R.string.ui_ozhidaetsya_pozitsiya_ili_yakor, name)
            }
        }
        "--autottl" -> {
            val m = Regex("""^\d{1,2}(?::\d{1,3}(?:-\d{1,3})?)?$""").matchEntire(value)
            if (m == null) errors += UiText.get(R.string.ui_autottl_format_delta_min_max)
        }
    }
}
