package dev.framecraft.app.connect

import android.content.Context
import java.util.Locale

object PsiphonRegions {
    private const val PREFS = "framecraft_psiphon_regions"
    private const val KEY_AVAILABLE = "available_regions"

    private val bundled = listOf(
        "AT", "AU", "BE", "CA", "CH", "CZ", "DE", "DK", "ES", "FI", "FR", "GB",
        "ID", "IE", "IN", "IT", "JP", "NL", "NO", "PL", "RO", "RS", "SE", "SG", "US",
    )

    private val names = mapOf(
        "AT" to "Austria",
        "AU" to "Australia",
        "BE" to "Belgium",
        "CA" to "Canada",
        "CH" to "Switzerland",
        "CZ" to "Czechia",
        "DE" to "Germany",
        "DK" to "Denmark",
        "ES" to "Spain",
        "FI" to "Finland",
        "FR" to "France",
        "GB" to "United Kingdom",
        "ID" to "Indonesia",
        "IE" to "Ireland",
        "IN" to "India",
        "IT" to "Italy",
        "JP" to "Japan",
        "NL" to "Netherlands",
        "NO" to "Norway",
        "PL" to "Poland",
        "RO" to "Romania",
        "RS" to "Serbia",
        "SE" to "Sweden",
        "SG" to "Singapore",
        "US" to "United States",
        "AE" to "United Arab Emirates",
        "AR" to "Argentina",
        "BG" to "Bulgaria",
        "BR" to "Brazil",
        "CL" to "Chile",
        "EE" to "Estonia",
        "GR" to "Greece",
        "HK" to "Hong Kong",
        "HU" to "Hungary",
        "IL" to "Israel",
        "IS" to "Iceland",
        "KR" to "South Korea",
        "LT" to "Lithuania",
        "LV" to "Latvia",
        "MD" to "Moldova",
        "MX" to "Mexico",
        "MY" to "Malaysia",
        "NZ" to "New Zealand",
        "PT" to "Portugal",
        "RU" to "Russia",
        "SK" to "Slovakia",
        "TR" to "Türkiye",
        "TW" to "Taiwan",
        "UA" to "Ukraine",
        "ZA" to "South Africa",
    )

    fun isCode(code: String): Boolean =
        code.length == 2 && code.all { it in 'A'..'Z' }

    fun name(code: String): String {
        val key = code.trim().uppercase(Locale.ROOT)
        return names[key] ?: key
    }

    fun label(code: String): String {
        val key = code.trim().uppercase(Locale.ROOT)
        val name = names[key] ?: return key
        return "$key · $name"
    }

    fun options(context: Context): List<String> {
        val cached = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AVAILABLE, "")
            .orEmpty()
            .split(',')
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter(::isCode)
        return (bundled + cached).distinct().sortedBy { name(it) }
    }

    fun remember(context: Context, codes: List<String>) {
        val clean = codes.map { it.trim().uppercase(Locale.ROOT) }.filter(::isCode).distinct().sorted()
        if (clean.isEmpty()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_AVAILABLE, clean.joinToString(","))
            .apply()
    }
}
