package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.NetworkTestReport
import dev.framecraft.app.base.NetworkTestRunner
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.DragSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NetworkTestSheet(
    visible: Boolean,
    strategy: BaseStrategy?,
    onDismiss: () -> Unit,
    onApplyMode: (String) -> Unit = {},
    onReport: (NetworkTestReport) -> Unit = {},
) {
    if (!visible) return
    val ctx = LocalContext.current
    var nonce by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<NetworkTestReport?>(null) }

    LaunchedEffect(visible, nonce) {
        running = true
        report = null
        report = runCatching {
            withContext(Dispatchers.IO) { NetworkTestRunner.run(ctx, strategy) }
        }.getOrNull()
        report?.let(onReport)
        running = false
    }

    DragSheet(visible = visible, onDismiss = onDismiss) { close ->
        Text(UiText.get(R.string.ui_proverka_seti), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (running) {
                    Text(UiText.get(R.string.ui_proverka_kanalov), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val current = report
                if (current != null) {
                    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        current.channels.forEach { channel ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(channel.title, style = MaterialTheme.typography.titleSmall)
                                    Text(channel.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    if (channel.ok) UiText.get(R.string.ui_ms, channel.rttMs) else "FAIL",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (channel.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    if (current.modeRecommendation.isNotBlank()) {
                        val mode = BaseModeCatalog.option(current.modeRecommendation)
                        Text(
                            UiText.get(R.string.ui_rekomendatsiya, mode.label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            current.modeReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (!running) {
                    Text(UiText.get(R.string.ui_proverka_ne_vypolnena), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mode = report?.modeRecommendation.orEmpty()
            if (mode.isNotBlank()) {
                TextButton(onClick = { nonce++ }, enabled = !running) { Text(UiText.get(R.string.ui_povtorit)) }
            }
            TextButton(onClick = close) { Text(UiText.get(R.string.ui_zakryt)) }
            if (mode.isNotBlank()) {
                TextButton(onClick = { onApplyMode(mode); close() }) { Text(UiText.get(R.string.ui_primenit_28aa22, BaseModeCatalog.label(mode))) }
            } else {
                TextButton(onClick = { nonce++ }, enabled = !running) { Text(UiText.get(R.string.ui_povtorit)) }
            }
        }
    }
}
