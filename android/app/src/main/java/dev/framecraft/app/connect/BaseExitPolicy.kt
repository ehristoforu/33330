package dev.framecraft.app.connect

import java.util.Locale

object BaseExitPolicy {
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
        if (selected.isEmpty()) "Авто" else selected.joinToString(", ")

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
