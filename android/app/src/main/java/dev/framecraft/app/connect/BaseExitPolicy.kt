package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.util.Locale

data class ExitPolicy(
    val allow: List<String>,
    val deny: List<String>,
    val intervalMs: Long,
) {
    val active: Boolean get() = allow.isNotEmpty() || deny.isNotEmpty()

    fun accepts(exitCountry: String): Boolean {
        if (!active) return true
        val code = exitCountry.trim().uppercase(Locale.ROOT)
        if (code.isEmpty()) return false
        if (code in deny) return false
        return allow.isEmpty() || code in allow
    }

    fun describe(): String = when {
        deny.isNotEmpty() -> UiText.get(R.string.ui_krome, deny.joinToString(", "))
        allow.isNotEmpty() -> UiText.get(R.string.ui_tolko, allow.joinToString(", "))
        else -> UiText.get(R.string.ui_avto)
    }
}

object BaseExitPolicy {
    const val DEFAULT_CHECK_SECONDS = 60
    const val MIN_CHECK_SECONDS = 1
    const val MAX_CHECK_SECONDS = 86_400

    private val ruLocale: Locale = Locale.Builder().setLanguage("ru").build()

    fun parse(raw: String): List<String> =
        raw.split(',', ' ', ';', '\n')
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
            .distinct()
            .sorted()

    fun serialize(codes: Collection<String>): String = parse(codes.joinToString(",")).joinToString(",")

    fun accepts(selected: List<String>, exitCountry: String): Boolean {
        if (selected.isEmpty()) return true
        val code = exitCountry.trim().uppercase(Locale.ROOT)
        return code.isNotEmpty() && code in selected
    }

    fun label(selected: List<String>): String =
        if (selected.isEmpty()) UiText.get(R.string.ui_avto) else selected.joinToString(", ")

    fun normalizeCheckSeconds(seconds: Int): Int =
        if (seconds <= 0) DEFAULT_CHECK_SECONDS else seconds.coerceIn(MIN_CHECK_SECONDS, MAX_CHECK_SECONDS)

    fun spec(selectedRaw: String, exclude: Boolean): String {
        val trimmed = selectedRaw.trim()
        val body = trimmed.trimStart('=')
        val negated = body.startsWith("!")
        val codes = parse(body.trimStart('!'))
        if (codes.isEmpty()) return ""
        val joined = codes.joinToString(",")
        return if (exclude || negated) "!$joined" else joined
    }

    fun parsePolicy(selectedRaw: String, exclude: Boolean, checkSeconds: Int): ExitPolicy {
        val body = selectedRaw.trim().trimStart('=')
        val negated = body.startsWith("!")
        val codes = parse(body.trimStart('!'))
        val deny = if (exclude || (negated && codes.isNotEmpty())) codes else emptyList()
        val allow = if (deny.isEmpty()) codes else emptyList()
        return ExitPolicy(
            allow = allow,
            deny = deny,
            intervalMs = normalizeCheckSeconds(checkSeconds) * 1000L,
        )
    }

    fun countryName(code: String): String {
        val clean = code.trim().uppercase(Locale.ROOT)
        if (clean.length != 2) return clean
        val name = runCatching {
            Locale.Builder().setRegion(clean).build().getDisplayCountry(ruLocale)
        }.getOrDefault("")
        return name.takeIf { it.isNotBlank() && !it.equals(clean, true) } ?: clean
    }

    fun allCountries(): List<Pair<String, String>> {
        val codes = runCatching { Locale.getISOCountries().toList() }.getOrDefault(emptyList())
        return codes.map { it.uppercase(Locale.ROOT) to countryName(it) }
            .sortedBy { it.second.lowercase(ruLocale) }
    }
}
