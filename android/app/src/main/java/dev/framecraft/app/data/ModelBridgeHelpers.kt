package dev.framecraft.app.data

import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal fun splitBridges(text: String): List<String> =
    text.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }

internal fun migrateBridgeProfiles(profiles: List<Profile>, sets: List<BridgeSet>): List<Profile> {
    if (sets.isEmpty()) return profiles
    val out = profiles.toMutableList()
    val seen = profiles.map { it.torBridgeGroup.trim() to it.torBridges.trim() }.toMutableSet()
    for (set in sets) {
        if (set.source == "profile" || set.bridges.isEmpty()) continue
        val group = set.name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) }
        for (raw in set.bridges) {
            val line = raw.trim()
            if (line.isBlank() || !seen.add(group to line)) continue
            out += Profile(
                name = "$group · ${bridgeLabel(line)}",
                carrier = "tor",
                provider = "",
                authMode = "",
                mode = "raw",
                torTransport = "custom",
                torBridges = line,
                torBridgeGroup = group,
            )
        }
    }
    return out
}

fun Profile.isBridgeProfile(): Boolean = carrier == "tor" || torBridgeGroup.isNotBlank()

fun Profile.isTunnelProfile(): Boolean = !isBridgeProfile()


fun bridgeLabel(line: String): String {
    val parts = line.trim().split(Regex("\\s+"))
    if (parts.isEmpty() || parts[0].isBlank()) return ""
    val addr = parts.getOrNull(1).orEmpty()
    return if (addr.isBlank()) parts[0] else "${parts[0]} · $addr"
}
