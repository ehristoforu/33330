package dev.framecraft.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun NetModeSwitch(
    mode: String,
    enabled: Boolean = true,
    tgOpen: Boolean = false,
    tgRunning: Boolean = false,
    tgBusy: Boolean = false,
    onChange: (String) -> Unit,
    onTgClick: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ProtocolChip("Base", mode == "base", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("base")
        }
        ProtocolChip("Tor", mode == "tor", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("tor")
        }
        ProtocolChip("DNS", mode == "dns", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("dns")
        }
        ProtocolChip("Turn", mode != "tor" && mode != "base" && mode != "dns", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("tunnel")
        }
        val tgLabel = buildString {
            append("TG")
            when {
                tgBusy -> append("…")
                tgRunning -> append(" •")
            }
        }
        ProtocolChip(tgLabel, tgOpen, modifier = Modifier.weight(1f)) {
            onTgClick()
        }
    }
}
