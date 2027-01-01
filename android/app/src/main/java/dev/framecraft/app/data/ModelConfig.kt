package dev.framecraft.app.data

import org.json.JSONArray
import org.json.JSONObject

data class AppConfig(
    val version: Int = 10,
    val activeId: String = "",
    val settings: AppSettings = AppSettings(),
    val profiles: List<Profile> = emptyList(),
    val managedHosts: List<ManagedHost> = emptyList(),
    val bridgeSets: List<BridgeSet> = emptyList(),
    val autoBridges: AutoBridgeCache = AutoBridgeCache(),
    val autoDns: DnsAutoCache = DnsAutoCache(),
    val tgRemote: TgRemoteCache = TgRemoteCache(),
    val subscriptions: List<DnsSubscription> = emptyList(),
) {
    fun toJson() = JSONObject().apply {
        put("version", version); put("activeId", activeId)
        put("settings", settingsToJson(settings))
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
        put("managedHosts", JSONArray().apply { managedHosts.forEach { put(it.toJson()) } })
        put("bridgeSets", JSONArray().apply { bridgeSets.forEach { put(it.toJson()) } })
        put("autoBridges", autoBridges.toJson())
        put("autoDns", autoDns.toJson())
        put("tgRemote", tgRemote.toJson())
        put("subscriptions", JSONArray().apply { subscriptions.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): AppConfig = decodeAppConfig(o)
    }
}
