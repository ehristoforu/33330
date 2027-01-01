package dev.framecraft.app.connect

import org.json.JSONArray
import org.json.JSONObject

data class MozillaUsage(
    val unlimited: Boolean = false,
    val limitBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val usedPercent: Double = 0.0,
    val resetAt: String = "",
    val checkedAt: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject?): MozillaUsage? {
            if (o == null) return null
            return MozillaUsage(
                unlimited = o.optBoolean("unlimited", false),
                limitBytes = o.optLong("limit_bytes", 0L),
                remainingBytes = o.optLong("remaining_bytes", 0L),
                usedBytes = o.optLong("used_bytes", 0L),
                usedPercent = o.optDouble("used_percent", 0.0),
                resetAt = o.optString("reset_at", ""),
                checkedAt = o.optString("checked_at", ""),
            )
        }
    }
}

data class MozillaAccount(
    val id: String = "",
    val email: String = "",
    val label: String = "",
    val name: String = "",
    val status: String = "",
    val reason: String = "",
    val reasonCode: String = "",
    val active: Boolean = false,
    val enabled: Boolean = true,
    val addedAt: String = "",
    val retryAt: String = "",
    val usage: MozillaUsage? = null,
    val deviceId: String = "",
) {
    val displayName: String get() = label.ifBlank { email.ifBlank { name.ifBlank { id } } }

    companion object {
        fun fromJson(o: JSONObject): MozillaAccount = MozillaAccount(
            id = o.optString("id", ""),
            email = o.optString("email", ""),
            label = o.optString("label", ""),
            name = o.optString("name", ""),
            status = o.optString("status", ""),
            reason = o.optString("reason", ""),
            reasonCode = o.optString("reason_code", ""),
            active = o.optBoolean("active", false),
            enabled = o.optBoolean("enabled", true),
            addedAt = o.optString("added_at", ""),
            retryAt = o.optString("retry_at", ""),
            usage = MozillaUsage.fromJson(o.optJSONObject("usage")),
            deviceId = o.optString("device_id", ""),
        )

        fun parseList(array: JSONArray?): List<MozillaAccount> {
            if (array == null) return emptyList()
            val out = ArrayList<MozillaAccount>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { out += fromJson(it) }
            }
            return out
        }
    }
}

data class MozillaServer(
    val addr: String = "",
    val countryName: String = "",
    val countryCode: String = "",
    val cityName: String = "",
    val cityCode: String = "",
    val recommended: Boolean = false,
) {
    val displayName: String
        get() {
            val title = CountryLabels.label(countryCode, countryName)
            val city = cityName.trim()
            val details = city.takeIf { it.isNotEmpty() && !it.equals(countryName.trim(), ignoreCase = true) }
            val base = title.ifBlank { city.ifBlank { countryName.trim() } }
            return when {
                details == null -> base
                base.isBlank() -> details
                else -> "$base ($details)"
            }
        }

    companion object {
        fun fromJson(o: JSONObject): MozillaServer? {
            val addr = o.optString("addr", "").trim()
            if (addr.isEmpty()) return null
            return MozillaServer(
                addr = addr,
                countryName = o.optString("country_name", ""),
                countryCode = o.optString("country_code", "").uppercase(),
                cityName = o.optString("city_name", ""),
                cityCode = o.optString("city_code", ""),
                recommended = o.optBoolean("recommended", false),
            )
        }

        fun parseList(array: JSONArray?): List<MozillaServer> {
            if (array == null) return emptyList()
            val out = ArrayList<MozillaServer>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { fromJson(it) }?.let { out += it }
            }
            return out.distinctBy { it.addr }
        }
    }
}

data class MozillaCountry(
    val code: String = "",
    val name: String = "",
    val count: Int = 0,
)

data class MozillaServerList(
    val updatedAt: String = "",
    val countries: List<MozillaCountry> = emptyList(),
    val servers: List<MozillaServer> = emptyList(),
    val selected: String = "",
) {
    fun serversFor(country: String): List<MozillaServer> {
        val code = country.trim().uppercase()
        val pool = if (code.isEmpty()) servers else servers.filter { it.countryCode == code }
        return pool.sortedWith(compareBy<MozillaServer> { it.countryName.lowercase() }.thenBy { it.cityName.lowercase() })
    }

    companion object {
        fun fromJson(o: JSONObject?): MozillaServerList {
            if (o == null) return MozillaServerList()
            val countriesArray = o.optJSONArray("countries")
            val countries = ArrayList<MozillaCountry>()
            if (countriesArray != null) {
                for (i in 0 until countriesArray.length()) {
                    val c = countriesArray.optJSONObject(i) ?: continue
                    val code = c.optString("code", "").uppercase()
                    if (code.isEmpty()) continue
                    countries += MozillaCountry(
                        code = code,
                        name = c.optString("name", "").ifBlank { code },
                        count = c.optInt("count", 0),
                    )
                }
            }
            return MozillaServerList(
                updatedAt = o.optString("updated_at", ""),
                countries = countries.filter { it.code != "REC" && it.code.length == 2 },
                servers = MozillaServer.parseList(o.optJSONArray("servers"))
                    .filter { !it.recommended && it.countryCode != "REC" },
                selected = o.optString("selected", ""),
            )
        }
    }
}
