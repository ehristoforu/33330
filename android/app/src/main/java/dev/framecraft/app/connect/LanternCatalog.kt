package dev.framecraft.app.connect

import org.json.JSONObject
import java.util.Locale

data class LanternServer(
    val tag: String,
    val type: String,
    val city: String,
    val country: String,
    val countryCode: String,
    val pingMs: Long,
    val probed: Boolean,
)

data class LanternSnapshot(
    val status: String = "",
    val servers: List<LanternServer> = emptyList(),
    val auto: Boolean = true,
    val selected: String = "",
    val current: String = "",
) {
    fun countries(): List<String> = servers.map { it.countryCode }.filter { it.isNotBlank() }.distinct().sorted()

    fun serversFor(country: String): List<LanternServer> {
        val clean = country.trim().uppercase(Locale.ROOT)
        val list = if (clean.isEmpty()) servers else servers.filter { it.countryCode.equals(clean, ignoreCase = true) }
        return list.sortedWith(compareBy({ !it.probed }, { if (it.probed) it.pingMs else Long.MAX_VALUE }, { it.country }))
    }

    companion object {
        fun fromJson(json: JSONObject): LanternSnapshot {
            val servers = json.optJSONArray("servers")?.let { array ->
                (0 until array.length()).mapNotNull { i ->
                    val o = array.optJSONObject(i) ?: return@mapNotNull null
                    val tag = o.optString("tag", "").trim()
                    if (tag.isEmpty()) return@mapNotNull null
                    LanternServer(
                        tag = tag,
                        type = o.optString("type", ""),
                        city = o.optString("city", ""),
                        country = o.optString("country", ""),
                        countryCode = o.optString("country_code", "").trim().uppercase(Locale.ROOT),
                        pingMs = o.optLong("ping_ms", 0L),
                        probed = o.optBoolean("probed", false),
                    )
                }
            }.orEmpty()
            return LanternSnapshot(
                status = json.optString("status", ""),
                servers = servers,
                auto = json.optBoolean("auto", true),
                selected = json.optString("selected", ""),
                current = json.optString("current", ""),
            )
        }
    }
}

object LanternCatalog {
    const val POOL_GLOBAL = "global"
    const val POOL_IRAN = "iran"

    const val DNS_RUSSIA = "russia"
    const val DNS_INTERNATIONAL = "international"
    const val DNS_IRAN = "iran"
    const val DNS_AUTO = "auto"
    const val DNS_CUSTOM = "custom"

    const val PROXY_PORT = 14986

    val pools = listOf(
        PresetOption(POOL_GLOBAL, "Мир"),
        PresetOption(POOL_IRAN, "Иран"),
    )

    val dnsRegions = listOf(
        PresetOption(DNS_RUSSIA, "Россия"),
        PresetOption(DNS_INTERNATIONAL, "Международный"),
        PresetOption(DNS_IRAN, "Иран"),
        PresetOption(DNS_AUTO, "Авто"),
        PresetOption(DNS_CUSTOM, "Свой"),
    )

    fun normalizePool(key: String): String {
        val clean = key.trim().lowercase(Locale.ROOT)
        return if (clean == POOL_IRAN || clean == "ir") POOL_IRAN else POOL_GLOBAL
    }

    fun normalizeDnsRegion(key: String): String {
        val clean = key.trim().lowercase(Locale.ROOT)
        return if (dnsRegions.any { it.key == clean }) clean else DNS_RUSSIA
    }

    fun localeFor(region: String, custom: String, deviceLocale: String, simCountry: String, timeZone: String): String =
        when (normalizeDnsRegion(region)) {
            DNS_RUSSIA -> "ru-RU"
            DNS_INTERNATIONAL -> "en-US"
            DNS_IRAN -> "fa-IR"
            DNS_CUSTOM -> custom.trim().takeIf { it.matches(Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{2,8})*")) } ?: "ru-RU"
            else -> {
                val sim = simCountry.trim().uppercase(Locale.ROOT)
                when {
                    sim == "IR" -> "fa-IR"
                    sim == "RU" -> "ru-RU"
                    timeZone == "Asia/Tehran" -> "fa-IR"
                    timeZone == "Europe/Moscow" -> "ru-RU"
                    else -> deviceLocale.trim().ifEmpty { "en-US" }
                }
            }
        }

    fun normalizePoolTag(pool: String): String = if (normalizePool(pool) == POOL_IRAN) "iran" else "global"

    fun serverLabel(server: LanternServer): String {
        val place = listOf(server.country, server.city).filter { it.isNotBlank() }.joinToString(" · ")
        val ping = if (server.probed && server.pingMs > 0) " · ${server.pingMs} мс" else ""
        return (place.ifBlank { server.tag }) + ping
    }
}
