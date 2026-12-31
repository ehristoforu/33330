package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.CRC32

data class RayRuleSetSpec(
    val tag: String,
    val url: String,
    val format: String = "binary",
)

object RayRuleSets {
    private const val GEOSITE_BASE = "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set"
    private const val GEOIP_BASE = "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set"
    private val nameRegex = Regex("""^[a-z0-9][a-z0-9._-]{0,63}$""")
    private val urlRegex = Regex("""^https?://\S+\.(srs|json)(\?\S*)?$""", RegexOption.IGNORE_CASE)

    private fun tagForUrl(url: String): String {
        val file = url.substringBefore('?').substringAfterLast('/')
        val normalized = when {
            file.endsWith(".srs", ignoreCase = true) -> file.dropLast(4) + "-srs"
            file.endsWith(".json", ignoreCase = true) -> file.dropLast(5) + "-json"
            else -> file
        }
        val crc = CRC32().apply { update(url.toByteArray(Charsets.UTF_8)) }.value
        return normalized + "-" + java.lang.Long.toHexString(crc).padStart(8, '0')
    }

    private fun formatFor(url: String): String =
        if (url.substringBefore('?').endsWith(".json", ignoreCase = true)) "source" else "binary"

    fun spec(kind: String, body: String): RayRuleSetSpec? {
        val value = body.trim()
        return when (kind) {
            "geosite", "geoip" -> {
                val name = value.lowercase()
                if (!nameRegex.matches(name)) return null
                val prefix = if (kind == "geosite") "geosite" else "geoip"
                val base = if (kind == "geosite") GEOSITE_BASE else GEOIP_BASE
                RayRuleSetSpec("$prefix-$name", "$base/$prefix-$name.srs", "binary")
            }
            "ruleset", "rule-set", "rule_set" -> {
                if (!urlRegex.matches(value)) return null
                RayRuleSetSpec(tagForUrl(value), value, formatFor(value))
            }
            else -> null
        }
    }

    fun toJson(spec: RayRuleSetSpec): JSONObject = JSONObject()
        .put("type", "remote")
        .put("tag", spec.tag)
        .put("format", spec.format)
        .put("url", spec.url)

    fun tagsJson(specs: List<RayRuleSetSpec>): JSONArray =
        JSONArray().also { array -> specs.forEach { array.put(it.tag) } }
}
