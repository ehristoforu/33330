package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject

internal fun decodeAppConfig(o: JSONObject): AppConfig {
    val s = o.optJSONObject("settings") ?: JSONObject()
    val oldVersion = o.optInt("version", 1)
    val storedPalette = s.optString("palette", if (oldVersion < 2) "mono" else "indigo")
    val palette = if (oldVersion < 5 && storedPalette == "mono") "indigo" else storedPalette

    var profiles = o.optJSONArray("profiles")?.let { a ->
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Profile.fromJson(it) } }
    } ?: emptyList()
    val sets = o.optJSONArray("bridgeSets")?.let { a ->
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { BridgeSet.fromJson(it) } }
    }?.toMutableList() ?: mutableListOf()

    profiles = profiles.map { p ->
        if (p.torBridges.isBlank() || p.torBridgeSetId.isNotBlank()) return@map p
        val existing = sets.firstOrNull { it.profileId == p.id && it.source == "profile" }
        val set = existing ?: BridgeSet(
            name = UiText.get(R.string.ui_mosty) + p.name.ifBlank { p.server.host },
            bridges = splitBridges(p.torBridges),
            source = "profile",
            profileId = p.id,
        ).also { sets += it }
        p.copy(torBridgeSetId = set.id)
    }

    var customSetId = s.optString("torCustomBridgeSetId")
    val legacyBridges = s.optString("torBridges")
    if (customSetId.isBlank() && legacyBridges.isNotBlank()) {
        val set = sets.firstOrNull { it.source == "legacy" } ?: BridgeSet(
            name = UiText.get(R.string.ui_moi_mosty),
            bridges = splitBridges(legacyBridges),
            source = "legacy",
        ).also { sets += it }
        customSetId = set.id
    }

    val auto = o.optJSONObject("autoBridges")?.let { AutoBridgeCache.fromJson(it) } ?: AutoBridgeCache()
    val autoDns = o.optJSONObject("autoDns")?.let { DnsAutoCache.fromJson(it) } ?: DnsAutoCache()
    val tgRemote = o.optJSONObject("tgRemote")?.let { TgRemoteCache.fromJson(it) } ?: TgRemoteCache()
    val subscriptions = o.optJSONArray("subscriptions")?.let { a ->
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { DnsSubscription.fromJson(it) } }
    }.orEmpty()

    val migratedProfiles = if (oldVersion < 4) migrateBridgeProfiles(profiles, sets) else profiles

    val routing = s.optJSONObject("routing")?.let { SplitTunnel.fromJson(it) }
        ?: (migratedProfiles.firstOrNull { it.id == o.optString("activeId") }
            ?: migratedProfiles.firstOrNull { it.split.mode != "off" })
            ?.split?.takeIf { it.mode != "off" }
        ?: SplitTunnel()
    return AppConfig(
        version = 10,
        activeId = o.optString("activeId"),
        settings = decodeAppSettings(s, oldVersion, palette, customSetId, legacyBridges, routing),
        profiles = migratedProfiles,
        managedHosts = o.optJSONArray("managedHosts")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { ManagedHost.fromJson(it) } }
        } ?: emptyList(),
        bridgeSets = sets,
        autoBridges = auto,
        autoDns = autoDns,
        tgRemote = tgRemote,
        subscriptions = subscriptions,
    )
}
