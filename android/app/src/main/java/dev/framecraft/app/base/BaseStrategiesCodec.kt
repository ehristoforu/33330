package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val ASSET_LIST = "base/strategies.list"

internal fun exportBaseStrategiesJson(strategies: List<BaseStrategy>): String {
    val array = JSONArray()
    strategies.forEach { s ->
        array.put(
            JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("description", s.description)
                put("tags", JSONArray(s.tags))
                put("protocol", s.protocol)
                put("sni", s.sni)
                put("domains", JSONArray(s.domains))
                put("ports", JSONArray(s.ports))
                put("weight", s.weight)
                put("args", JSONArray(s.args))
                put("enabled", s.enabled)
            },
        )
    }
    return array.toString()
}

internal fun importBaseStrategiesJson(text: String): List<BaseStrategy> {
    val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
    val out = ArrayList<BaseStrategy>()
    for (i in 0 until array.length()) {
        val o = array.optJSONObject(i) ?: continue
        val id = o.optString("id").trim()
        if (id.isEmpty()) continue
        val argsArray = o.optJSONArray("args")
        val args = if (argsArray != null) {
            (0 until argsArray.length()).mapNotNull { argsArray.optString(it).takeIf { v -> v.isNotBlank() } }
        } else {
            splitBaseStrategyArgs(o.optString("args"))
        }
        val tagsArray = o.optJSONArray("tags")
        val tags = if (tagsArray != null) (0 until tagsArray.length()).mapNotNull { tagsArray.optString(it).takeIf { v -> v.isNotBlank() } } else emptyList()
        val domainsArray = o.optJSONArray("domains")
        val domains = if (domainsArray != null) (0 until domainsArray.length()).mapNotNull { domainsArray.optString(it).takeIf { v -> v.isNotBlank() } } else emptyList()
        val portsArray = o.optJSONArray("ports")
        val ports = if (portsArray != null) (0 until portsArray.length()).mapNotNull { portsArray.optInt(it).takeIf { v -> v > 0 } } else emptyList()
        out += BaseStrategy(
            id = id,
            name = o.optString("name").ifBlank { id },
            description = o.optString("description"),
            tags = tags,
            protocol = o.optString("protocol").ifBlank { "any" },
            sni = o.optString("sni"),
            domains = domains,
            ports = ports,
            weight = o.optInt("weight", 0),
            args = args,
            enabled = o.optBoolean("enabled", true),
        )
    }
    return out
}

internal fun formatBaseStrategyToml(s: BaseStrategy): String = buildString {
    appendLine("[[strategy]]")
    appendLine("id = \"${escapeTomlString(s.id)}\"")
    appendLine("name = \"${escapeTomlString(s.label)}\"")
    if (s.description.isNotBlank()) appendLine("description = \"${escapeTomlString(s.description)}\"")
    if (s.tags.isNotEmpty()) appendLine("tags = [${s.tags.joinToString(", ") { "\"${escapeTomlString(it)}\"" }}]")
    appendLine("protocol = \"${escapeTomlString(s.protocol)}\"")
    if (s.sni.isNotBlank()) appendLine("sni = \"${escapeTomlString(s.sni)}\"")
    if (s.domains.isNotEmpty()) appendLine("domains = [${s.domains.joinToString(", ") { "\"${escapeTomlString(it)}\"" }}]")
    if (s.ports.isNotEmpty()) appendLine("ports = [${s.ports.joinToString(", ")}]")
    appendLine("weight = ${s.weight}")
    appendLine("enabled = ${s.enabled}")
    appendLine("args = [")
    s.args.forEach { appendLine("  \"${escapeTomlString(it)}\",") }
    appendLine("]")
}

private fun escapeTomlString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

internal fun parseBaseStrategies(text: String): List<BaseStrategy> =
    runCatching { parseBaseStrategiesUnsafe(text) }.getOrDefault(emptyList())

private fun parseBaseStrategiesUnsafe(text: String): List<BaseStrategy> {
    val root = BaseToml.parse(text)
    @Suppress("UNCHECKED_CAST")
    val entries = root["strategy"] as? List<Map<String, Any>> ?: return emptyList()
    return entries.mapIndexedNotNull { i, e ->
        val id = (e["id"] as? String)?.trim().orEmpty()
        if (id.isEmpty()) return@mapIndexedNotNull null
        val args = when (val a = e["args"]) {
            is List<*> -> a.mapNotNull { it?.toString() }
            is String -> splitBaseStrategyArgs(a)
            else -> emptyList()
        }
        val tags = when (val t = e["tags"]) {
            is List<*> -> t.mapNotNull { it?.toString() }
            is String -> t.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        BaseStrategy(
            id = id,
            name = (e["name"] as? String) ?: id,
            description = (e["description"] as? String).orEmpty(),
            tags = tags,
            protocol = (e["protocol"] as? String) ?: "any",
            sni = (e["sni"] as? String).orEmpty(),
            domains = (e["domains"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList(),
            ports = (e["ports"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList(),
            weight = (e["weight"] as? Number)?.toInt() ?: 0,
            args = args,
            enabled = e["enabled"] as? Boolean ?: true,
        )
    }
}

internal fun loadLegacyBaseStrategies(context: Context): List<BaseStrategy> = runCatching {
    context.assets.open(ASSET_LIST).bufferedReader().useLines { lines ->
        lines.map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapIndexed { i, line ->
                BaseStrategy(
                    id = "legacy-${i + 1}",
                    name = UiText.get(R.string.ui_strategiya_9ad975, i + 1),
                    args = splitBaseStrategyArgs(line),
                )
            }
            .toList()
    }
}.getOrDefault(emptyList())
