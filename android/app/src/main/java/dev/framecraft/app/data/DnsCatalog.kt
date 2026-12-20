package dev.framecraft.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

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
    val resolvers: List<DnsResolverPreset>,
) {
    fun toJson() = JSONObject()
        .put("resolvers", JSONArray().apply { resolvers.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject) = DnsCatalogData(
            o.optJSONArray("resolvers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(DnsResolverPreset::fromJson) } }.orEmpty(),
        )
    }
}

object DnsCatalog {
    private const val FILE = "dns_catalog.json"
    private const val PREFS = "dns_mode"

    fun load(context: Context): DnsCatalogData {
        val file = File(context.filesDir, FILE)
        if (file.isFile) {
            val raw = runCatching { JSONObject(file.readText()) }.getOrNull()
            if (raw != null) {
                val data = DnsCatalogData.fromJson(raw)
                if (raw.has("keys")) save(context, data)
                return data
            }
        }
        val data = loadBuiltinResolvers(context)
        save(context, data)
        return data
    }

    private fun loadBuiltinResolvers(context: Context): DnsCatalogData {
        val resolverList = mutableListOf<DnsResolverPreset>()
        runCatching {
            val text = context.assets.open("dns/resolvers.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            for (name in root.keys()) {
                val servers = parseServers(root.optString(name))
                if (servers.isNotEmpty()) resolverList.add(DnsResolverPreset("builtin-$name", name, servers))
            }
        }
        return DnsCatalogData(resolverList)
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

    fun upsertAndSelect(
        context: Context,
        keyId: String,
        name: String,
        servers: List<String>,
        autoSelect: Boolean = true,
    ): DnsResolverPreset? {
        val clean = servers.map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 253 && it.none(Char::isISOControl) }
            .distinct()
        if (clean.isEmpty()) return null
        val data = load(context)
        val presetName = name.trim().take(64).ifBlank { clean.first() }
        val existing = data.resolvers.firstOrNull { it.name.equals(presetName, ignoreCase = true) && it.servers == clean }
            ?: data.resolvers.firstOrNull { it.servers == clean }
        val uniqueName = when {
            existing != null -> existing.name
            data.resolvers.any { it.name.equals(presetName, ignoreCase = true) } -> {
                var candidate = presetName.take(40) + " · " + clean.first().take(20)
                var index = 2
                while (data.resolvers.any { it.name.equals(candidate, ignoreCase = true) }) {
                    candidate = presetName.take(40) + " #" + index
                    index++
                }
                candidate
            }
            else -> presetName
        }
        val preset = existing?.copy(servers = clean)
            ?: DnsResolverPreset(id = "preset-" + UUID.randomUUID().toString(), name = uniqueName, servers = clean)
        val next = if (existing != null) {
            data.resolvers.map { if (it.id == existing.id) preset else it }
        } else {
            data.resolvers + preset
        }
        save(context, data.copy(resolvers = next))
        if (autoSelect) {
            val currentId = selectedResolverId(context)
            val currentKey = selectedKeyId(context)
            val valid = currentId.isNotBlank() && next.any { it.id == currentId }
            if (!valid || currentKey != keyId) select(context, keyId, preset.id)
        }
        return preset
    }

    fun findPreset(context: Context, id: String): DnsResolverPreset? =
        load(context).resolvers.firstOrNull { it.id == id }

    fun parseServers(raw: String): List<String> = raw.lines()
        .flatMap { it.split(',', ' ', ';') }
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= 253 && it.none(Char::isISOControl) }
        .distinct()
}
