package dev.unitt.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Верхний переключатель режима: TURN, WARP или Tor. */
@Composable
fun NetModeSwitch(
    mode: String,
    enabled: Boolean = true,
    onChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProtocolChip("Turn", mode != "tor" && mode != "warp", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("tunnel")
        }
        ProtocolChip("WARP", mode == "warp", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("warp")
        }
        ProtocolChip("Tor", mode == "tor", modifier = Modifier.weight(1f)) {
            if (enabled) onChange("tor")
        }
    }
}
