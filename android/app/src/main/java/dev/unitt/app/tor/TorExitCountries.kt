package dev.unitt.app.tor

import java.util.Locale

data class ExitCountry(val code: String, val name: String)

/** Набор стран как в Orbot Regionalization, без дублей. */
val EXIT_COUNTRY_CODES: List<String> = listOf(
    "DE", "AT", "SE", "CH", "IS", "CA", "US", "ES", "FR", "BG", "PL", "AU",
    "BR", "CZ", "DK", "FI", "GB", "HU", "NL", "JP", "RO", "RU", "SG", "UA",
)

val EXIT_COUNTRIES: List<ExitCountry> = EXIT_COUNTRY_CODES.map { code ->
    ExitCountry(code, Locale("", code).displayCountry.ifBlank { code })
}

fun exitCountryByCode(code: String): ExitCountry? {
    val c = normalizeExitCode(code) ?: return null
    return EXIT_COUNTRIES.firstOrNull { it.code == c }
}

fun normalizeExitCode(code: String): String? {
    val c = code.trim().uppercase()
    return c.takeIf { it.length == 2 && it in EXIT_COUNTRY_CODES }
}
