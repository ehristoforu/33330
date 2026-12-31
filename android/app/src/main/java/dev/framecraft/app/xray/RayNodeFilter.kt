package dev.framecraft.app.xray

import dev.framecraft.app.data.AppSettings
import org.json.JSONObject

object RayNodeFilter {
    private val separators = charArrayOf(',', ';', '\n', '\r')

    private fun tokens(raw: String): List<String> =
        raw.split(*separators).map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    private fun hostOf(node: XrayNode): String =
        RayCdn.serverAndPort(node)?.first?.lowercase().orEmpty()

    private fun isInsecure(node: XrayNode): Boolean {
        val obj = runCatching { JSONObject(node.configJson) }.getOrNull() ?: return false
        val tls = obj.optJSONObject("tls")
        if (tls != null && (tls.optBoolean("insecure", false) || tls.optBoolean("allowInsecure", false))) return true
        val stream = obj.optJSONObject("streamSettings") ?: return false
        return stream.optJSONObject("tlsSettings")?.optBoolean("allowInsecure", false) == true
    }

    private fun matches(node: XrayNode, token: String): Boolean {
        val name = node.name.lowercase()
        val protocol = node.protocol.lowercase()
        val host = hostOf(node)
        return name.contains(token) || protocol == token || protocol.contains(token) || host.contains(token)
    }

    fun apply(nodes: List<XrayNode>, settings: AppSettings): List<XrayNode> {
        val include = tokens(settings.rayFilterInclude)
        val exclude = tokens(settings.rayFilterExclude)
        val protocols = tokens(settings.rayFilterProtocols).toSet()
        val dropInsecure = settings.rayDropInsecure
        if (include.isEmpty() && exclude.isEmpty() && protocols.isEmpty() && !dropInsecure) return nodes
        return nodes.filter { node ->
            if (protocols.isNotEmpty() && node.protocol.lowercase() !in protocols) return@filter false
            if (dropInsecure && isInsecure(node)) return@filter false
            if (include.isNotEmpty() && include.none { matches(node, it) }) return@filter false
            if (exclude.any { matches(node, it) }) return@filter false
            true
        }.distinctBy { it.fingerprint }
    }
}
