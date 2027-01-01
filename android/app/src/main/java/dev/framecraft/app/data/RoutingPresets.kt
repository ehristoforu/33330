package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.net.IDN

data class RoutingPreset(
    val id: String,
    val name: String,
    val description: String,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
)

enum class DomainRuleError { INVALID, DUPLICATE, CONFLICT, LIMIT }

data class DomainRuleOutcome(
    val domain: String? = null,
    val error: DomainRuleError? = null,
    val existing: String? = null,
)

object RoutingPresets {
    const val MAX_DOMAIN_RULES = 256

    private val ruTlds = setOf(".ru", ".su", ".xn--p1ai")

    val bankPackages = RoutingPresetPackages.items
    val ruDomains = RoutingPresetDomains.ru
    val ruCidrs = RoutingPresetCidrs.ru

    val forumsDomains = listOf("4pda.to", "ntc.party", "rutracker.org")
    val socialDomains = listOf(
        "instagram.com", "facebook.com", "x.com", "twitter.com", "medium.com", "patreon.com",
        "threads.net", "tiktok.com", "discord.com", "reddit.com",
    )
    val aiDomains = listOf(
        "chatgpt.com", "openai.com", "claude.ai", "anthropic.com", "gemini.google.com",
        "proton.me", "perplexity.ai", "huggingface.co",
    )
    val mediaDomains = listOf(
        "youtube.com", "youtu.be", "spotify.com", "netflix.com", "twitch.tv", "soundcloud.com",
        "github.com", "gitlab.com", "stackoverflow.com",
    )

    val presets = listOf(
        RoutingPreset(
            id = "banks",
            name = UiText.get(R.string.ui_prilozheniya_rf),
            description = UiText.get(R.string.ui_banki_gosuslugi_marketpleysy_i_servisy_rf_idut_n),
            packages = bankPackages,
        ),
        RoutingPreset(
            id = "domains",
            name = UiText.get(R.string.ui_domeny_rf),
            description = UiText.get(R.string.ui_rossiyskie_domeny_i_servisy_idut_napryamuyu),
            domains = ruDomains,
        ),
        RoutingPreset(
            id = "cidrs",
            name = UiText.get(R.string.ui_ip_rf),
            description = UiText.get(R.string.ui_podseti_rossiyskih_provayderov_i_servisov_idut_n),
            cidrs = ruCidrs,
        ),
        RoutingPreset(
            id = "full",
            name = UiText.get(R.string.ui_vse_rf),
            description = UiText.get(R.string.ui_prilozheniya_domeny_i_ip_podseti_rf_napryamuyu_o),
            packages = bankPackages,
            domains = ruDomains,
            cidrs = ruCidrs,
        ),
        RoutingPreset(
            id = "forums",
            name = UiText.get(R.string.ui_forumy),
            description = UiText.get(R.string.ui_vybrannye_ploschadki_razreshayutsya_napryamuyu),
            domains = forumsDomains,
        ),
        RoutingPreset(
            id = "social",
            name = UiText.get(R.string.ui_sotsseti),
            description = UiText.get(R.string.ui_sotsialnye_platformy_razreshayutsya_napryamuyu),
            domains = socialDomains,
        ),
        RoutingPreset(
            id = "ai",
            name = UiText.get(R.string.ui_ii_servisy),
            description = UiText.get(R.string.ui_servisy_ii_i_svyazannye_domeny_idut_napryamuyu),
            domains = aiDomains,
        ),
        RoutingPreset(
            id = "media",
            name = UiText.get(R.string.ui_media_i_razrabotka),
            description = UiText.get(R.string.ui_mediaplatformy_i_ploschadki_dlya_razrabotki_idut),
            domains = mediaDomains,
        ),
    )

    fun byId(id: String): RoutingPreset? = presets.firstOrNull { it.id == id }

    fun normalizeDomain(raw: String): String? {
        var value = raw.trim().lowercase()
        value = when {
            value.startsWith("https://") -> value.removePrefix("https://")
            value.startsWith("http://") -> value.removePrefix("http://")
            else -> value
        }
        val pathAt = value.indexOfAny(charArrayOf('/', '?', '#'))
        if (pathAt >= 0) value = value.substring(0, pathAt)
        var trimmed = value.removePrefix("*.").trimEnd('.')
        val suffix = trimmed.startsWith(".")
        var s = trimmed.removePrefix(".")
        val colonAt = s.indexOf(':')
        if (colonAt >= 0) {
            val port = s.substring(colonAt + 1).toIntOrNull()
            if (port == null || port !in 1..65535) return null
            s = s.substring(0, colonAt)
        }
        if (s.isEmpty() || s.contains(' ') || s.contains('/') || s.contains(':')) return null
        if (!s.contains('.') && s != "рф" && s != "xn--p1ai" && !suffix) return null
        return if (suffix) ".$s" else s
    }

    fun addDomain(existing: List<String>, raw: String): DomainRuleOutcome {
        val clean = normalizeDomain(raw) ?: return DomainRuleOutcome(error = DomainRuleError.INVALID)
        val canonical = asciiDomain(clean) ?: return DomainRuleOutcome(error = DomainRuleError.INVALID)
        if (existing.any { asciiDomain(normalizeDomain(it) ?: return@any false) == canonical }) {
            return DomainRuleOutcome(error = DomainRuleError.DUPLICATE)
        }
        var overlap: String? = null
        for (rule in existing) {
            val other = asciiDomain(normalizeDomain(rule) ?: continue) ?: continue
            if (overlapsDomain(canonical, other)) {
                overlap = rule
                break
            }
        }
        if (overlap != null) {
            return DomainRuleOutcome(error = DomainRuleError.CONFLICT, existing = overlap)
        }
        if (existing.size >= MAX_DOMAIN_RULES) {
            return DomainRuleOutcome(error = DomainRuleError.LIMIT)
        }
        return DomainRuleOutcome(domain = clean)
    }

    private fun overlapsDomain(first: String, second: String): Boolean {
        val a = first.removePrefix(".").lowercase()
        val b = second.removePrefix(".").lowercase()
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.endsWith(".$b") || b.endsWith(".$a")
    }

    fun asciiDomain(raw: String): String? {
        val normalized = normalizeDomain(raw) ?: return null
        val suffix = normalized.startsWith(".")
        val clean = normalized.removePrefix(".")
        if (clean.isEmpty()) return null
        val ascii = runCatching { IDN.toASCII(clean, IDN.ALLOW_UNASSIGNED) }.getOrNull()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: clean
        return if (suffix) ".$ascii" else ascii
    }

    fun engineDomainRules(domains: List<String>): Pair<List<String>, Boolean> {
        val out = LinkedHashSet<String>()
        var ruDomestic = false
        domains.forEach { raw ->
            val rule = asciiDomain(normalizeDomain(raw) ?: return@forEach) ?: return@forEach
            if (rule in ruTlds) ruDomestic = true
            out += rule
        }
        return out.toList() to ruDomestic
    }

    fun apply(split: SplitTunnel, preset: RoutingPreset): SplitTunnel =
        SplitTunnel(
            mode = "exclude",
            packages = split.packages + preset.packages,
            cidrs = split.cidrs + preset.cidrs,
            domains = split.domains + preset.domains,
        ).let {
            it.copy(
                packages = it.packages.distinct(),
                cidrs = it.cidrs.distinct(),
                domains = it.domains.distinct(),
            )
        }

    fun without(split: SplitTunnel, preset: RoutingPreset): SplitTunnel =
        SplitTunnel(
            mode = if (split.packages.isEmpty() && split.cidrs.isEmpty() && split.domains.isEmpty()) "off" else split.mode,
            packages = split.packages - preset.packages.toSet(),
            cidrs = split.cidrs - preset.cidrs.toSet(),
            domains = split.domains - preset.domains.toSet(),
        )

    fun contains(split: SplitTunnel, preset: RoutingPreset): Boolean =
        preset.packages.all { it in split.packages } &&
            preset.cidrs.all { it in split.cidrs } &&
            preset.domains.all { it in split.domains }

    fun matchesDomain(host: String, domains: List<String>): Boolean {
        val h = asciiDomain(host) ?: return false
        if (h.isEmpty() || h.startsWith(".")) return false
        return domains.any { rule ->
            val r = asciiDomain(normalizeDomain(rule) ?: return@any false) ?: return@any false
            if (r.startsWith(".")) h.endsWith(r) || h == r.removePrefix(".")
            else h == r || h.endsWith(".$r")
        }
    }
}
