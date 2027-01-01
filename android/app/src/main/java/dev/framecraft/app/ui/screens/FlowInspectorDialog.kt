package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tunnel.BaseFlow

private fun flowRuleAction(flow: BaseFlow): String = when {
    flow.action.startsWith("direct") -> "direct"
    flow.action.startsWith("warp") -> "warp"
    flow.action == "block" -> "block"
    else -> "dpi"
}

private fun flowActionLabel(action: String): String = when {
    action.startsWith("direct") -> UiText.get(R.string.ui_napryamuyu)
    action == "block" -> UiText.get(R.string.ui_zapret)
    action == "dpi" -> UiText.get(R.string.ui_profil_9f0878)
    else -> action
}

private fun flowTarget(flow: BaseFlow): String {
    val host = flow.host.trim()
    if (host.isNotEmpty()) return host
    return flow.ip.trim()
}

private fun flowLine(flow: BaseFlow): String {
    val target = flowTarget(flow)
    val port = if (flow.port > 0) ":${flow.port}" else ""
    val group = if (flow.groupId >= 0) " · #${flow.groupId}" else ""
    val transport = flow.transport.ifBlank { "tcp" }
    return "$transport $target$port → ${flowActionLabel(flow.action)}$group"
}

@Composable
fun FlowInspectorDialog(
    visible: Boolean,
    flows: List<BaseFlow>,
    onPin: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_potoki)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (flows.isEmpty()) {
                    Text(
                        UiText.get(R.string.ui_potokov_poka_net),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                flows.asReversed().forEach { flow ->
                    val host = flowTarget(flow)
                    val action = flowRuleAction(flow)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            flowLine(flow),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
                        if (host.isNotBlank()) {
                            TextButton(onClick = { onPin(host, action) }) { Text(UiText.get(R.string.ui_zakrepit)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
