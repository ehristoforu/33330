package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

data class SmartDnsCategory(val key: String, val label: String)

object MasqueSmartDns {
    private const val DEFAULT_AI_TARGET = "https://cloudflare-dns.com/dns-query"
    private val allowedCategories = listOf("ai", "games", "music", "social", "work_dev")

    val categories = listOf(
        SmartDnsCategory("ai", "AI"),
        SmartDnsCategory("games", "Игры"),
        SmartDnsCategory("music", "Музыка"),
        SmartDnsCategory("social", "Соцсети"),
        SmartDnsCategory("work_dev", "Работа"),
    )

    private val extraAiDomains = listOf(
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

    fun apply(obj: JSONObject, settings: AppSettings) {
        val providerUrl = BaseModeCatalog.dnsUrlFor(settings.warpDnsPreset)
        val cats = if (settings.masqueSmartDns) selectedCategories(settings) else emptyList()
        val aiEnabled = settings.masqueSmartDns && "ai" in cats
        val gamesEnabled = settings.masqueSmartDns && "games" in cats
        val custom = if (settings.masqueSmartDns) customDomains(settings) else emptyList()
        val rules = ArrayList<JSONObject>()
        if (gamesEnabled) {
            supercellDomains.forEach { domain ->
                rules += JSONObject().put("domain", domain).put("target", "nullsproxy")
            }
        }
        if (providerUrl.isNotBlank()) {
            if (aiEnabled) {
                extraAiDomains.forEach { domain ->
                    rules += JSONObject().put("domain", domain).put("target", DEFAULT_AI_TARGET)
                }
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
        if (aiEnabled) smartList.addAll(extraAiDomains)
        custom.forEach { if (it !in smartList) smartList.add(it) }
        obj.put("dnsMode", "selective")
        if (aiEnabled) {
            obj.put("dnsPreset", "custom")
            obj.put("customDnsEndpoint", DEFAULT_AI_TARGET)
        }
        if (gamesEnabled) obj.put("gamesDnsPreset", "game_auto")
        if (cats.isNotEmpty()) obj.put("enabledDnsCategories", JSONArray(cats))
        if (smartList.isNotEmpty()) obj.put("customSmartDomains", JSONArray(smartList))
        if (rules.isNotEmpty()) obj.put("domainRules", JSONArray(rules))
    }
}
