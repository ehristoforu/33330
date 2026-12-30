package dev.framecraft.app.connect

import java.util.Locale

object CountryLabels {
    private val ruLocale: Locale = Locale.Builder().setLanguage("ru").build()

    fun flag(code: String): String {
        val clean = code.trim().uppercase(Locale.ROOT)
        if (clean.length != 2 || clean.any { it !in 'A'..'Z' }) return "\uD83C\uDF10"
        return buildString {
            for (ch in clean) appendCodePoint(0x1F1E6 + (ch - 'A'))
        }
    }

    fun name(code: String, fallback: String = ""): String {
        val clean = code.trim().uppercase(Locale.ROOT)
        val localized = if (clean.length == 2 && clean.all { it in 'A'..'Z' }) {
            runCatching {
                Locale.Builder().setRegion(clean).build().getDisplayCountry(ruLocale)
            }.getOrDefault("")
        } else {
            ""
        }
        if (localized.isNotBlank() && !localized.equals(clean, ignoreCase = true)) return localized
        val extra = fallback.trim()
        if (extra.isNotBlank() && !extra.equals(clean, ignoreCase = true)) return extra
        return clean
    }

    fun label(code: String, fallback: String = ""): String {
        val clean = code.trim().uppercase(Locale.ROOT)
        val title = name(clean, fallback)
        if (title.isBlank()) return ""
        return if (clean.length == 2 && clean.all { it in 'A'..'Z' }) "${flag(clean)} $title" else title
    }
}
