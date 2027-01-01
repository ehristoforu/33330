package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyTester
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.BaseTestProfiles
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.StrategyOperatorCatalog

@Composable
fun StrategyPickerDialog(
    strategies: List<BaseStrategy>,
    selectedId: String,
    onPick: (BaseStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    val wifi = remember { BaseSmartPicker.isWifi(ctx) }
    val operatorKey = remember { BaseSmartPicker.operatorKey(ctx) }
    val operator = remember(operatorKey) { StrategyOperatorCatalog.profile(operatorKey) }
    val cached = remember(strategies) {
        BaseTestCache.load(ctx).groupBy { it.strategyId }.mapValues { (_, list) -> list.maxByOrNull { it.atMs } }
    }
    val filtered = remember(strategies, query, cached, operator, wifi) {
        val q = query.trim().lowercase()
        strategies.distinctBy { it.id }.filter { s ->
            q.isEmpty() ||
                s.label.lowercase().contains(q) ||
                s.id.lowercase().contains(q) ||
                s.description.lowercase().contains(q) ||
                s.tags.any { it.lowercase().contains(q) }
        }.sortedWith(
            compareByDescending<BaseStrategy> { it.id == BaseMlAnalyzer.DYNAMIC_ID }
                .thenByDescending { cached[it.id]?.ratio ?: -1.0 }
                .thenByDescending { StrategyOperatorCatalog.affinity(it, operator, wifi) }
                .thenBy { cached[it.id]?.avgMs?.takeIf { ms -> ms > 0 } ?: Long.MAX_VALUE }
                .thenBy { cached[it.id]?.oob ?: false }
                .thenByDescending { it.weight },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_strategii, filtered.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(UiText.get(R.string.ui_poisk)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    buildString {
                        append(BaseSmartPicker.networkLabel(wifi))
                        if (operator != null) append(" · ${operator.label}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(filtered, key = { it.id }) { st ->
                        val score = cached[st.id]
                        val scoreLabel = BaseStrategyTester.scoreLabel(score)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactileClick { onPick(st) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = st.id == selectedId, onClick = { onPick(st) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    st.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = buildList {
                                    if (scoreLabel.isNotBlank()) add(scoreLabel)
                                    if (st.tags.isNotEmpty()) {
                                        val tags = st.tags.filterNot { it.startsWith("template:") }
                                        if (tags.isNotEmpty()) add(tags.joinToString(" "))
                                    }
                                }.joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
