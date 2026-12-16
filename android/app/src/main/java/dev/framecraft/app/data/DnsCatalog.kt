package dev.framecraft.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class DnsKeyPreset(
    val id: String,
    val name: String,
    val protocol: String,
    val key: String,
) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("protocol", protocol).put("key", key)

    companion object {
        fun fromJson(o: JSONObject) = DnsKeyPreset(
            o.optString("id").ifBlank { UUID.randomUUID().toString() },
            o.optString("name"), o.optString("protocol"), o.optString("key"),
        )
    }
}

data class DnsResolverPreset(
    val id: String,
    val name: String,
    val servers: List<String>,
) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("servers", JSONArray(servers))

    companion object {
        fun fromJson(o: JSONObject) = DnsResolverPreset(
            o.optString("id").ifBlank { UUID.randomUUID().toString() },
            o.optString("name"),
            o.optJSONArray("servers")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),
        )
    }
}

data class DnsCatalogData(
    val keys: List<DnsKeyPreset>,
    val resolvers: List<DnsResolverPreset>,
) {
    fun toJson() = JSONObject()
        .put("keys", JSONArray().apply { keys.forEach { put(it.toJson()) } })
        .put("resolvers", JSONArray().apply { resolvers.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject) = DnsCatalogData(
            o.optJSONArray("keys")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(DnsKeyPreset::fromJson) } }.orEmpty(),
            o.optJSONArray("resolvers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(DnsResolverPreset::fromJson) } }.orEmpty(),
        )
    }
}

object DnsCatalog {
    val protocols = listOf("StormDNS", "CottenDNS", "SlipNet", "MasterDNS", "Soar", "DNSTT", "VayDNS", "Slipstream")
    private const val FILE = "dns_catalog.json"
    private const val PREFS = "dns_mode"

    fun load(context: Context): DnsCatalogData {
        val file = File(context.filesDir, FILE)
        if (file.isFile) {
            runCatching { return DnsCatalogData.fromJson(JSONObject(file.readText())) }
        }
        val data = loadBuiltin(context)
        save(context, data)
        return data
    }

    fun builtinKeys(context: Context): List<DnsKeyPreset> =
        loadBuiltin(context).keys.filter { it.id.startsWith("builtin-") }

    private fun loadBuiltin(context: Context): DnsCatalogData {
        val keys = mutableListOf<DnsKeyPreset>()
        val resolverList = mutableListOf<DnsResolverPreset>()
        runCatching {
            val text = context.assets.open("dns/protocols.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            for (protocol in root.keys()) {
                val items = root.optJSONObject(protocol)?.optJSONArray("keys") ?: continue
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val key = item.optString("key").trim()
                    if (key.isEmpty()) continue
                    keys.add(DnsKeyPreset("builtin-$protocol-$i", item.optString("name", "$protocol ${i + 1}"), protocol, key))
                }
            }
        }
        runCatching {
            val text = context.assets.open("dns/resolvers.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            for (name in root.keys()) {
                val servers = parseServers(root.optString(name))
                if (servers.isNotEmpty()) resolverList.add(DnsResolverPreset("builtin-$name", name, servers))
            }
        }
        return DnsCatalogData(keys, resolverList)
    }

    fun save(context: Context, data: DnsCatalogData) {
        File(context.filesDir, FILE).writeText(data.toJson().toString())
    }

    fun selectedKeyId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", "").orEmpty()

    fun selectedResolverId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("resolver", "").orEmpty()

    fun select(context: Context, keyId: String, resolverId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("key", keyId).putString("resolver", resolverId).apply()
    }

    fun parseServers(raw: String): List<String> = raw.lines()
        .flatMap { it.split(',', ' ', ';') }
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= 253 && it.none(Char::isISOControl) }
        .distinct()
}
