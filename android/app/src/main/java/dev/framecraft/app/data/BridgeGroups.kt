package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class BridgeGroupView(
    val name: String,
    val source: String,
    val profiles: List<Profile>,
    val isAuto: Boolean,
    val count: Int,
)

fun buildBridgeGroups(cfg: AppConfig): List<BridgeGroupView> {
    val out = mutableListOf<BridgeGroupView>()
    if (cfg.autoBridges.bridges.isNotEmpty()) {
        out += BridgeGroupView(
            name = UiText.get(R.string.ui_avto),
            source = cfg.autoBridges.source.ifBlank { "auto" },
            profiles = emptyList(),
            isAuto = true,
            count = cfg.autoBridges.bridges.size,
        )
    }
    val byGroup = cfg.profiles
        .filter { it.isBridgeProfile() && it.torBridgeGroup.isNotBlank() }
        .groupBy { it.torBridgeGroup }
        .toSortedMap()
    for ((name, list) in byGroup) {
        out += BridgeGroupView(name, "custom", list, false, list.size)
    }
    val known = byGroup.keys.map { it.lowercase() }.toSet()
    for (set in cfg.bridgeSets) {
        if (set.bridges.isEmpty() || set.name.lowercase() in known) continue
        out += BridgeGroupView(set.name.ifBlank { UiText.get(R.string.ui_moi_mosty) }, set.source, emptyList(), false, set.bridges.size)
    }
    return out
}
