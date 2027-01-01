package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONArray
import org.json.JSONObject

data class ProtonServer(
    val id: String = "",
    val name: String = "",
    val exitCountry: String = "",
    val entryCountry: String = "",
    val city: String = "",
    val load: Int = 0,
    val score: Double = 0.0,
    val entryIp: String = "",
    val publicKey: String = "",
) {
    val cleanName: String get() = name.replace("-FREE#", "_")
    val displayName: String
        get() {
            val title = if (exitCountry.length == 2) CountryLabels.label(exitCountry) else cleanName
            val details = buildList {
                if (city.isNotBlank()) add(city.trim())
                add(UiText.get(R.string.ui_nagruzka, load))
            }.joinToString(", ")
            return "$title ($details)"
        }
    val valid: Boolean get() = id.isNotBlank() && entryIp.isNotBlank() && publicKey.isNotBlank()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("exitCountry", exitCountry)
        .put("entryCountry", entryCountry)
        .put("city", city)
        .put("load", load)
        .put("score", score)
        .put("entryIp", entryIp)
        .put("publicKey", publicKey)

    companion object {
        fun fromJson(o: JSONObject?): ProtonServer? {
            if (o == null) return null
            val server = ProtonServer(
                id = clean(o, "id"),
                name = clean(o, "name"),
                exitCountry = clean(o, "exitCountry").uppercase(),
                entryCountry = clean(o, "entryCountry").uppercase(),
                city = clean(o, "city"),
                load = o.optInt("load", 0).coerceIn(0, 100),
                score = o.optDouble("score", 0.0),
                entryIp = clean(o, "entryIp"),
                publicKey = clean(o, "publicKey"),
            )
            return server.takeIf { it.valid }
        }

        fun parseList(array: JSONArray?): List<ProtonServer> {
            if (array == null) return emptyList()
            val out = ArrayList<ProtonServer>(array.length())
            for (i in 0 until array.length()) {
                fromJson(array.optJSONObject(i))?.let { out += it }
            }
            return out.distinctBy { it.id }
        }

        fun clean(o: JSONObject, key: String): String {
            if (!o.has(key) || o.isNull(key)) return ""
            return o.optString(key, "").trim().let { if (it == "null") "" else it }
        }
    }
}

data class ProtonCache(
    val sessionJson: String = "",
    val expiresAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val servers: List<ProtonServer> = emptyList(),
    val apiBase: String = ProtonClient.API_BASE,
) {
    val hasSession: Boolean get() = sessionJson.isNotBlank() && sessionJson != "null"

    fun sessionValid(nowMs: Long, marginMs: Long): Boolean =
        hasSession && expiresAtMs > nowMs + marginMs

    fun countries(): List<String> = servers.map { it.exitCountry }.filter { it.length == 2 }.distinct().sorted()

    fun serversFor(country: String): List<ProtonServer> {
        val code = country.trim().uppercase()
        val pool = if (code.length == 2) servers.filter { it.exitCountry == code } else servers
        return pool.sortedWith(compareBy<ProtonServer> { it.load }.thenBy { it.name.lowercase() })
    }

    fun toJson(): JSONObject {
        val arr = JSONArray()
        servers.forEach { arr.put(it.toJson()) }
        return JSONObject()
            .put("sessionJson", sessionJson)
            .put("expiresAtMs", expiresAtMs)
            .put("updatedAtMs", updatedAtMs)
            .put("servers", arr)
            .put("apiBase", apiBase)
    }

    companion object {
        fun fromJson(raw: String): ProtonCache? = runCatching {
            val o = JSONObject(raw)
            if (o.optString("apiBase", "") != ProtonClient.API_BASE) return null
            ProtonCache(
                sessionJson = if (o.has("sessionJson") && !o.isNull("sessionJson")) o.optString("sessionJson", "") else "",
                expiresAtMs = o.optLong("expiresAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
                servers = ProtonServer.parseList(o.optJSONArray("servers")),
            )
        }.getOrNull()
    }
}
