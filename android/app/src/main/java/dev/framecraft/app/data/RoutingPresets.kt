package dev.framecraft.app.data

import java.net.IDN

data class RoutingPreset(
    val id: String,
    val name: String,
    val description: String,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
)

object RoutingPresets {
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
            name = "Приложения РФ",
            description = "Банки, Госуслуги, маркетплейсы и сервисы РФ идут напрямую.",
            packages = bankPackages,
        ),
        RoutingPreset(
            id = "domains",
            name = "Домены РФ",
            description = "Российские домены и сервисы идут напрямую.",
            domains = ruDomains,
        ),
        RoutingPreset(
            id = "cidrs",
            name = "IP РФ",
            description = "Подсети российских провайдеров и сервисов идут напрямую.",
            cidrs = ruCidrs,
        ),
        RoutingPreset(
            id = "full",
            name = "Всё РФ",
            description = "Приложения, домены и IP-подсети РФ напрямую; остальное — через туннель.",
            packages = bankPackages,
            domains = ruDomains,
            cidrs = ruCidrs,
        ),
        RoutingPreset(
            id = "forums",
            name = "Форумы",
            description = "Выбранные площадки исключаются из туннеля при разрешении имён.",
            domains = forumsDomains,
        ),
        RoutingPreset(
            id = "social",
            name = "Соцсети",
            description = "Социальные платформы исключаются из туннеля при разрешении имён.",
            domains = socialDomains,
        ),
        RoutingPreset(
            id = "ai",
            name = "ИИ-сервисы",
            description = "Сервисы ИИ и связанные домены исключаются из туннеля.",
            domains = aiDomains,
        ),
        RoutingPreset(
            id = "media",
            name = "Медиа и разработка",
            description = "Медиаплатформы и площадки для разработки исключаются из туннеля.",
            domains = mediaDomains,
        ),
    )

    fun byId(id: String): RoutingPreset? = presets.firstOrNull { it.id == id }

    fun normalizeDomain(raw: String): String? {
        val trimmed = raw.trim().lowercase().removePrefix("*.").trimEnd('.')
        val suffix = trimmed.startsWith(".")
        val s = trimmed.removePrefix(".")
        if (s.isEmpty() || s.contains(' ') || s.contains('/') || s.contains(':')) return null
        if (!s.contains('.') && s != "рф" && s != "xn--p1ai" && !suffix) return null
        return if (suffix) ".$s" else s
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
