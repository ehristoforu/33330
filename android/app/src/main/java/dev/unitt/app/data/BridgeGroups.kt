package dev.unitt.app.data

/** Группа мостов для вкладки «Мосты»: авто-кэш, наборы профилей, legacy-наборы. */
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
            name = "Авто",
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
        out += BridgeGroupView(set.name.ifBlank { "Мои мосты" }, set.source, emptyList(), false, set.bridges.size)
    }
    return out
}
