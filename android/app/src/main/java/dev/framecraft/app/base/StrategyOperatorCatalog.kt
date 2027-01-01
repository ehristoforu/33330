package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.util.Locale

data class StrategyOperatorProfile(
    val key: String,
    val label: String,
    val aliases: List<String>,
    val mccMnc: Set<String>,
    val prefersCleanSplit: Boolean = false,
    val prefersFakePrimary: Boolean = false,
    val avoidOobFirstGroup: Boolean = false,
    val recommendsMss: Boolean = false,
    val recommendedStrategyIds: List<String> = emptyList(),
    val preferredTemplateIds: List<String> = emptyList(),
)

object StrategyOperatorCatalog {
    val universal = StrategyOperatorProfile(
        key = "universal",
        label = UiText.get(R.string.ui_universalnyy),
        aliases = emptyList(),
        mccMnc = emptySet(),
    )

    val profiles = listOf(
        StrategyOperatorProfile(
            key = "mts",
            label = UiText.get(R.string.ui_mts_2b3026),
            aliases = listOf("mts", UiText.get(R.string.ui_mts), "mts rus", UiText.get(R.string.ui_mts_rossiya)),
            mccMnc = setOf("25001"),
            recommendsMss = true,
            recommendedStrategyIds = listOf(
                "real-29-operator-mts-megafon",
                "real-35-pq-tls-youtube",
                "real-36-aggressive-16kb",
                "real-39-circular-universal",
            ),
            preferredTemplateIds = listOf(
                "mno-mss-window-chain",
                "long-hello-split-disorder",
                "window16k-sack-guard",
                "mno-wifi-mss-chain",
            ),
        ),
        StrategyOperatorProfile(
            key = "megafon",
            label = UiText.get(R.string.ui_megafon_a06290),
            aliases = listOf("megafon", UiText.get(R.string.ui_megafon), "mega fon", "mega"),
            mccMnc = setOf("25002"),
            recommendsMss = true,
            recommendedStrategyIds = listOf(
                "real-29-operator-mts-megafon",
                "real-35-pq-tls-youtube",
                "real-36-aggressive-16kb",
                "real-39-circular-universal",
            ),
            preferredTemplateIds = listOf(
                "mno-mss-window-chain",
                "long-hello-split-disorder",
                "window16k-sack-guard",
                "mno-wifi-mss-chain",
            ),
        ),
        StrategyOperatorProfile(
            key = "tele2",
            label = "Tele2 / T2 / Yota",
            aliases = listOf("tele2", UiText.get(R.string.ui_tele2), "t2", UiText.get(R.string.ui_t2), "yota", UiText.get(R.string.ui_yota), "tinkoff", UiText.get(R.string.ui_tinkoff)),
            mccMnc = setOf("25020", "25011"),
            prefersFakePrimary = true,
            recommendedStrategyIds = listOf(
                "real-30-operator-tele2-yota",
                "real-37-mobile-disoob-rescue",
                "real-35-pq-tls-youtube",
                "real-40-whitelist-ru-decoy",
            ),
            preferredTemplateIds = listOf(
                "mobile-clone-safe-ttl",
                "mobile-lowttl-rescue",
                "mobile-clone-chain",
                "long-hello-split-disorder",
            ),
        ),
        StrategyOperatorProfile(
            key = "beeline",
            label = UiText.get(R.string.ui_bilayn_ff9c2e),
            aliases = listOf("beeline", UiText.get(R.string.ui_bilayn), "vimpelcom", UiText.get(R.string.ui_vympelkom)),
            mccMnc = setOf("25099"),
            recommendedStrategyIds = listOf(
                "real-31-operator-beeline",
                "real-35-pq-tls-youtube",
                "real-36-aggressive-16kb",
                "real-39-circular-universal",
            ),
            preferredTemplateIds = listOf(
                "beeline-split-chain",
                "window16k-sack-guard",
                "mno-wifi-mss-chain",
            ),
        ),
        StrategyOperatorProfile(
            key = "rostelecom",
            label = UiText.get(R.string.ui_rostelekom_dom_ru),
            aliases = listOf("rostelecom", UiText.get(R.string.ui_rostelekom), UiText.get(R.string.ui_dom_ru), "dom ru", "domru", "rt"),
            mccMnc = setOf("25003"),
            prefersCleanSplit = true,
            avoidOobFirstGroup = true,
            recommendedStrategyIds = listOf(
                "real-32-operator-rostelecom",
                "real-33-operator-rostelecom-mobile",
                "real-34-wifi-clean-multirec",
                "real-38-http-tls-combo",
                "real-40-whitelist-ru-decoy",
            ),
            preferredTemplateIds = listOf(
                "rt-clean-host-split",
                "wifi-clean-multirec",
                "rt-mobile-window-chain",
                "groups-rotation-cache",
            ),
        ),
        StrategyOperatorProfile(
            key = "motiv",
            label = UiText.get(R.string.ui_motiv_d723c6),
            aliases = listOf("motiv", UiText.get(R.string.ui_motiv)),
            mccMnc = setOf("25035"),
            recommendedStrategyIds = listOf(
                "real-31-operator-beeline",
                "real-35-pq-tls-youtube",
                "real-37-mobile-disoob-rescue",
            ),
            preferredTemplateIds = listOf(
                "beeline-split-chain",
                "long-hello-split-disorder",
            ),
        ),
    )

    fun detect(carrier: String, mccMnc: String = ""): StrategyOperatorProfile? {
        val codes = mccMnc.split(Regex("[^0-9]+"))
            .mapNotNull { code -> code.takeIf { it.length >= 5 }?.take(5) }
        if (codes.isNotEmpty()) {
            profiles.firstOrNull { profile -> codes.any { it in profile.mccMnc } }?.let { return it }
        }
        val normalized = normalize(carrier)
        if (normalized.isBlank()) return null
        return profiles.firstOrNull { profile ->
            profile.aliases.any { alias -> matchesAlias(normalized, alias) }
        }
    }

    fun profile(key: String): StrategyOperatorProfile? =
        profiles.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }

    fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^a-zа-я0-9]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    fun networkKind(wifi: Boolean, mobile: Boolean, ethernet: Boolean): String = when {
        mobile -> "mobile"
        wifi -> "wifi"
        ethernet -> "ethernet"
        else -> "other"
    }

    fun affinity(strategy: BaseStrategy, profile: StrategyOperatorProfile?, wifi: Boolean?): Int {
        var score = 0
        if (profile != null) {
            if (strategy.tags.any { it.equals(profile.key, ignoreCase = true) }) score += 30
            if (strategy.tags.any { it.equals("operator", ignoreCase = true) }) score += 6
            if (strategy.id in profile.recommendedStrategyIds) score += 18
        }
        if (wifi != null) {
            val wanted = if (wifi) "wifi" else "mobile"
            val other = if (wifi) "mobile" else "wifi"
            if (strategy.tags.any { it.equals(wanted, ignoreCase = true) }) score += 12
            if (wifi && strategy.tags.any { it.equals("ethernet", ignoreCase = true) }) score += 4
            if (strategy.tags.any { it.equals(other, ignoreCase = true) }) score -= 4
        }
        if (profile?.prefersCleanSplit == true && strategy.tags.any { it.equals("clean", ignoreCase = true) }) score += 8
        if (profile?.avoidOobFirstGroup == true && strategy.tags.any { it.equals("no-oob", ignoreCase = true) }) score += 8
        if (profile?.prefersFakePrimary == true && strategy.tags.any { it.equals("chameleon", ignoreCase = true) }) score += 8
        if (profile?.recommendsMss == true && strategy.tags.any { it.equals("mss", ignoreCase = true) }) score += 8
        return score
    }

    private fun matchesAlias(normalized: String, alias: String): Boolean {
        val clean = normalize(alias)
        if (clean.isBlank()) return false
        val padded = " $normalized "
        if (padded.contains(" $clean ")) return true
        return clean.length >= 4 && normalized.contains(clean)
    }
}
