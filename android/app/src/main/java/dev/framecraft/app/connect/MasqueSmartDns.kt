package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

data class SmartDnsCategory(val key: String, val label: String)

object MasqueSmartDns {
    private val allowedCategories = listOf("ai", "games", "music", "social", "work_dev")

    val categories = listOf(
        SmartDnsCategory("ai", "AI"),
        SmartDnsCategory("games", UiText.get(R.string.ui_igry)),
        SmartDnsCategory("music", UiText.get(R.string.ui_muzyka)),
        SmartDnsCategory("social", UiText.get(R.string.ui_sotsseti)),
        SmartDnsCategory("work_dev", UiText.get(R.string.ui_rabota)),
    )

    private val aiDomains = listOf(
        "geller-pa.googleapis.com",
        "signaler-pa.googleapis.com",
        "waa-pa.googleapis.com",
        "jnn-pa.googleapis.com",
        "bard-pa.googleapis.com",
        "alkalimakersuite-pa.clients6.google.com",
        "aisandbox-pa.googleapis.com",
        "aistudio.google.com",
        "notebooklm.google.com",
        "labs.google",
        "generativelanguage.googleapis.com",
        "gemini.google.com",
        "chatgpt.com",
        "openai.com",
        "oaistatic.com",
        "oaiusercontent.com",
        "claude.ai",
        "anthropic.com",
        "claudeusercontent.com",
        "grok.com",
        "x.ai",
        "perplexity.ai",
        "copilot.microsoft.com",
        "sydney.bing.com",
        "huggingface.co",
        "hf.co",
        "mistral.ai",
        "deepseek.com",
        "chat.deepseek.com",
        "poe.com",
        "character.ai",
        "midjourney.com",
        "suno.com",
        "runwayml.com",
        "elevenlabs.io",
        "meta.ai",
        "lmarena.ai",
        "together.ai",
        "groq.com",
        "openrouter.ai",
    )

    private val supercellDomains = listOf(
        "supercell.com",
        "supercell.net",
        "supercellid.com",
        "supercellstore.com",
        "brawlstars.com",
        "brawlstarsgame.com",
        "clashroyale.com",
        "clashroyaleapp.com",
        "clashofclans.com",
        "clashmini.com",
        "squadbustersgame.com",
        "haydaygame.com",
        "boombeach.com",
    )

    private val musicDomains = listOf(
        "spotify.com",
        "scdn.co",
        "spotifycdn.com",
        "soundcloud.com",
        "sndcdn.com",
        "deezer.com",
        "dzcdn.net",
        "tidal.com",
        "music.apple.com",
        "music.youtube.com",
        "qobuz.com",
        "audiomack.com",
        "pandora.com",
    )

    private val socialDomains = listOf(
        "instagram.com",
        "cdninstagram.com",
        "facebook.com",
        "fbcdn.net",
        "messenger.com",
        "whatsapp.com",
        "whatsapp.net",
        "telegram.org",
        "t.me",
        "x.com",
        "twitter.com",
        "twimg.com",
        "tiktok.com",
        "tiktokcdn.com",
        "threads.net",
        "bsky.app",
        "bsky.social",
        "reddit.com",
        "redd.it",
        "discord.com",
        "discordapp.com",
        "discord.gg",
        "linkedin.com",
        "snapchat.com",
        "pinterest.com",
        "tumblr.com",
        "mastodon.social",
    )

    private val workDomains = listOf(
        "github.com",
        "githubusercontent.com",
        "githubassets.com",
        "gitlab.com",
        "bitbucket.org",
        "docker.com",
        "docker.io",
        "npmjs.org",
        "pypi.org",
        "crates.io",
        "nuget.org",
        "maven.org",
        "gradle.org",
        "vercel.com",
        "netlify.com",
        "cloudflare.com",
        "figma.com",
        "notion.so",
        "slack.com",
        "linear.app",
        "atlassian.com",
        "bitwarden.com",
        "1password.com",
        "lastpass.com",
        "proton.me",
        "jetbrains.com",
        "stackoverflow.com",
        "huggingface.co",
        "colab.research.google.com",
    )

    private fun domainsFor(category: String): List<String> = when (category) {
        "ai" -> aiDomains
        "games" -> supercellDomains
        "music" -> musicDomains
        "social" -> socialDomains
        "work_dev" -> workDomains
        else -> emptyList()
    }

    fun selectedCategories(settings: AppSettings): List<String> =
        settings.masqueDnsCategories.split(',')
            .map { it.trim().lowercase() }
            .filter { it in allowedCategories }
            .distinct()

    fun toggleCategory(current: String, key: String): String {
        val selected = current.split(',')
            .map { it.trim().lowercase() }
            .filter { it in allowedCategories }
            .toMutableList()
        if (!selected.remove(key)) selected.add(key)
        return allowedCategories.filter { it in selected }.joinToString(",")
    }

    fun customDomains(settings: AppSettings): List<String> =
        settings.masqueSmartDomains.split(',', ' ', '\n', '\r', '\t')
            .map { it.trim().lowercase().removePrefix("*.").trimEnd('.') }
            .filter { it.isNotEmpty() && it.contains('.') && !it.contains(' ') }
            .distinct()
            .take(128)

    fun smartActive(settings: AppSettings): Boolean =
        settings.masqueSmartDns && (selectedCategories(settings).isNotEmpty() || customDomains(settings).isNotEmpty())

    fun usesVirtualDns(settings: AppSettings): Boolean =
        BaseModeCatalog.dnsUrlFor(settings.warpDnsPreset).isNotBlank() || smartActive(settings)

    fun smartTarget(settings: AppSettings): String =
        DnsCatalog.smartTarget(settings.smartDnsProvider, settings.smartDnsCustomUrl)

    private fun categoryDomainRules(cats: List<String>, target: String): List<JSONObject> {
        val domains = LinkedHashSet<String>()
        cats.filter { it != "games" }.forEach { cat ->
            if (cat == "ai") domains.addAll(aiDomains) else domains.addAll(domainsFor(cat))
        }
        return domains.map { domain -> JSONObject().put("domain", domain).put("target", target) }
    }

    fun apply(obj: JSONObject, settings: AppSettings) {
        val providerUrl = BaseModeCatalog.dnsUrlFor(settings.warpDnsPreset)
        val cats = if (settings.masqueSmartDns) selectedCategories(settings) else emptyList()
        val aiEnabled = settings.masqueSmartDns && "ai" in cats
        val gamesEnabled = settings.masqueSmartDns && "games" in cats
        val custom = if (settings.masqueSmartDns) customDomains(settings) else emptyList()
        val aiTarget = smartTarget(settings)
        val rules = ArrayList<JSONObject>()
        if (gamesEnabled) {
            supercellDomains.forEach { domain ->
                rules += JSONObject().put("domain", domain).put("target", "nullsproxy")
            }
        }
        if (providerUrl.isNotBlank()) {
            if (settings.masqueSmartDns && cats.isNotEmpty()) {
                rules += categoryDomainRules(cats, aiTarget)
            }
            obj.put("dnsMode", "full_custom")
            obj.put("dnsPreset", "custom")
            obj.put("customDnsEndpoint", providerUrl)
            if (gamesEnabled) {
                obj.put("gamesDnsPreset", "game_auto")
                obj.put("enabledDnsCategories", JSONArray(listOf("games")))
            }
            if (custom.isNotEmpty()) obj.put("customSmartDomains", JSONArray(custom))
            if (rules.isNotEmpty()) obj.put("domainRules", JSONArray(rules))
            return
        }
        if (!smartActive(settings)) {
            obj.put("dnsMode", "standard")
            return
        }
        val smartList = ArrayList<String>()
        cats.forEach { cat ->
            if (cat != "games") {
                domainsFor(cat).forEach { domain ->
                    if (domain !in smartList) smartList.add(domain)
                }
            }
        }
        custom.forEach { if (it !in smartList) smartList.add(it) }
        obj.put("dnsMode", "selective")
        if (cats.any { it != "games" }) {
            obj.put("dnsPreset", "custom")
            obj.put("customDnsEndpoint", aiTarget)
        }
        if (gamesEnabled) obj.put("gamesDnsPreset", "game_auto")
        if (cats.isNotEmpty()) obj.put("enabledDnsCategories", JSONArray(cats))
        if (smartList.isNotEmpty()) obj.put("customSmartDomains", JSONArray(smartList))
        if (rules.isNotEmpty()) obj.put("domainRules", JSONArray(rules))
    }
}
