package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile

internal fun AppViewModel.addBridgeGroupImpl(name: String, lines: List<String>) {
    val cfg = _cfg.value
    val group = name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) }
    val seen = cfg.profiles.map { it.torBridgeGroup to it.torBridges }.toMutableSet()
    val added = lines.map { it.trim() }
        .filter { it.isNotBlank() && !it.startsWith("#") && seen.add(group to it) }
        .map { line ->
            Profile(
                name = "$group · ${dev.framecraft.app.data.bridgeLabel(line)}",
                carrier = "tor",
                provider = "",
                authMode = "",
                mode = "raw",
                torTransport = "custom",
                torBridges = line,
                torBridgeGroup = group,
            )
        }
    if (added.isEmpty()) {
        notify(UiText.get(R.string.ui_net_novyh_mostov))
        return
    }
    val next = cfg.copy(profiles = cfg.profiles + added)
    store.save(next)
    _cfg.value = next
    notify(UiText.get(R.string.ui_dobavleno_mostov, added.size))
}

internal fun AppViewModel.removeBridgeGroupImpl(group: String) {
    _cfg.value = store.removeBridgeGroup(group)
}

internal fun AppViewModel.renameBridgeGroupImpl(old: String, newName: String) {
    _cfg.value = store.renameBridgeGroup(old, newName)
}

internal fun AppViewModel.deleteProfileImpl(id: String) {
    _cfg.value = store.removeProfile(id)
}

internal fun AppViewModel.setActiveImpl(id: String) {
    _cfg.value = store.setActive(id)
}
