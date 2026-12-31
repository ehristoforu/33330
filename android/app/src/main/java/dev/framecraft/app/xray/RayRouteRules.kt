package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class RayRouteSet(
    val directSuffixes: List<String> = emptyList(),
    val directKeywords: List<String> = emptyList(),
    val directCidrs: List<String> = emptyList(),
    val blockSuffixes: List<String> = emptyList(),
    val blockKeywords: List<String> = emptyList(),
    val blockCidrs: List<String> = emptyList(),
    val directRuleSets: List<RayRuleSetSpec> = emptyList(),
    val blockRuleSets: List<RayRuleSetSpec> = emptyList(),
)

object RayRouteRules {
    private val ipv4Cidr = Regex("""^\d{1,3}(\.\d{1,3}){3}(/\d{1,2})?$""")
    private val ipv6Cidr = Regex("""^[0-9a-fA-F:]+(/\d{1,3})?$""")
    private val domainToken = Regex("""^[a-z0-9*_.-]+\.[a-z0-9*_.-]+$""")
    private val keywordToken = Regex("""^[a-z0-9_.*-]+$""")

    private fun validCidr(raw: String): Boolean {
        val value = raw.trim()
        if (ipv4Cidr.matches(value)) {
            val prefix = value.substringAfter('/', "32").toIntOrNull() ?: return false
            return prefix in 0..32
        }
        if (!ipv6Cidr.matches(value) || !value.contains(':')) return false
        val prefix = value.substringAfter('/', "128").toIntOrNull() ?: return false
        return prefix in 0..128
    }

    private fun cleanDomain(raw: String): String =
        raw.trim().trimStart('.').lowercase().takeIf { it.isNotEmpty() && domainToken.matches(it) }.orEmpty()

    private fun addDomain(target: MutableList<String>, raw: String) {
        val clean = cleanDomain(raw)
        if (clean.isNotEmpty() && clean !in target) target += clean
    }

    private fun addCidr(target: MutableList<String>, raw: String) {
        val clean = raw.trim()
        if (validCidr(clean) && clean !in target) target += clean
    }

    fun parse(raw: String): RayRouteSet {
        val directSuffixes = ArrayList<String>()
        val directKeywords = ArrayList<String>()
        val directCidrs = ArrayList<String>()
        val blockSuffixes = ArrayList<String>()
        val blockKeywords = ArrayList<String>()
        val blockCidrs = ArrayList<String>()
        val directRuleSets = ArrayList<RayRuleSetSpec>()
        val blockRuleSets = ArrayList<RayRuleSetSpec>()
        val items = raw.split('\n', '\r', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        for (item in items) {
            var value = item
            val block = value.startsWith("!") || value.startsWith("block:", ignoreCase = true)
            if (value.startsWith("!")) value = value.substring(1).trim()
            if (value.startsWith("block:", ignoreCase = true)) value = value.substringAfter(':').trim()
            val kind = value.substringBefore(':', "").lowercase()
            val body = if (value.contains(':')) value.substringAfter(':').trim() else value
            val suffixTarget = if (block) blockSuffixes else directSuffixes
            val keywordTarget = if (block) blockKeywords else directKeywords
            val cidrTarget = if (block) blockCidrs else directCidrs
            val ruleSetTarget = if (block) blockRuleSets else directRuleSets
            when (kind) {
                "domain", "suffix" -> addDomain(suffixTarget, body)
                "keyword" -> body.trim().lowercase().takeIf { keywordToken.matches(it) }?.let { if (it !in keywordTarget) keywordTarget += it }
                "ip", "cidr" -> addCidr(cidrTarget, body)
                "geosite", "geoip", "ruleset", "rule-set", "rule_set" -> {
                    RayRuleSets.spec(kind, body)?.let { spec ->
                        if (ruleSetTarget.none { it.tag == spec.tag }) ruleSetTarget += spec
                    }
                }
                else -> {
                    val whole = value.trim()
                    when {
                        validCidr(whole) -> addCidr(cidrTarget, whole)
                        whole.contains('.') && !whole.contains(':') -> addDomain(suffixTarget, whole)
                        else -> whole.lowercase().takeIf { keywordToken.matches(it) }?.let { if (it !in keywordTarget) keywordTarget += it }
                    }
                }
            }
        }
        return RayRouteSet(
            directSuffixes = directSuffixes,
            directKeywords = directKeywords,
            directCidrs = directCidrs,
            blockSuffixes = blockSuffixes,
            blockKeywords = blockKeywords,
            blockCidrs = blockCidrs,
            directRuleSets = directRuleSets,
            blockRuleSets = blockRuleSets,
        )
    }

    private fun ruleJson(
        suffixes: List<String>,
        keywords: List<String>,
        cidrs: List<String>,
        ruleSets: List<RayRuleSetSpec>,
        reject: Boolean,
    ): JSONObject? {
        if (suffixes.isEmpty() && keywords.isEmpty() && cidrs.isEmpty() && ruleSets.isEmpty()) return null
        val rule = JSONObject()
        if (suffixes.isNotEmpty()) rule.put("domain_suffix", JSONArray(suffixes))
        if (keywords.isNotEmpty()) rule.put("domain_keyword", JSONArray(keywords))
        if (cidrs.isNotEmpty()) rule.put("ip_cidr", JSONArray(cidrs))
        if (ruleSets.isNotEmpty()) rule.put("rule_set", RayRuleSets.tagsJson(ruleSets))
        if (reject) rule.put("action", "reject") else rule.put("outbound", "direct")
        return rule
    }

    fun ruleObjects(raw: String): List<JSONObject> {
        val set = parse(raw)
        val rules = ArrayList<JSONObject>()
        ruleJson(set.blockSuffixes, set.blockKeywords, set.blockCidrs, set.blockRuleSets, reject = true)?.let { rules += it }
        ruleJson(set.directSuffixes, set.directKeywords, set.directCidrs, set.directRuleSets, reject = false)?.let { rules += it }
        return rules
    }

    fun ruleSets(raw: String): List<RayRuleSetSpec> {
        val set = parse(raw)
        return (set.blockRuleSets + set.directRuleSets).distinctBy { it.tag }
    }

    fun parseDns(raw: String, tag: String, detour: String?): JSONObject? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value == "local" || value == "system") {
            return JSONObject().put("type", "local").put("tag", tag)
        }
        val withScheme = if (value.contains("://")) value else "https://$value"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        val type = when (scheme) {
            "udp" -> "udp"
            "tcp" -> "tcp"
            "tls" -> "tls"
            "https", "h3", "http3" -> "https"
            else -> return null
        }
        val defaultPort = when (type) {
            "tcp", "udp" -> 53
            "tls" -> 853
            else -> 443
        }
        val port = uri.port.takeIf { it in 1..65535 } ?: defaultPort
        val server = JSONObject().put("type", type).put("tag", tag).put("server", host)
        if (port != defaultPort) server.put("server_port", port)
        if (!detour.isNullOrBlank()) server.put("detour", detour)
        return server
    }
}
