package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.BaseExitPolicy
import dev.framecraft.app.ui.components.DragSheet
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.Locale

@Composable
internal fun ExitCountriesSection(
    selectedRaw: String,
    exclude: Boolean,
    checkSeconds: Int,
    enabled: Boolean,
    onSave: (String) -> Unit,
    onExclude: (Boolean) -> Unit,
    onCheckSeconds: (Int) -> Unit,
) {
    val selected = remember(selectedRaw) { BaseExitPolicy.parse(selectedRaw) }
    var picker by remember { mutableStateOf(false) }
    var intervalText by remember(checkSeconds) { mutableStateOf(checkSeconds.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(UiText.get(R.string.ui_strany_vyhoda), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtocolChip(UiText.get(R.string.ui_avto), selected.isEmpty(), enabled = enabled) { onSave("") }
            selected.forEach { code ->
                ProtocolChip("$code · ${BaseExitPolicy.countryName(code)}", true, enabled = enabled) {
                    onSave(BaseExitPolicy.serialize(selected - code))
                }
            }
            ProtocolChip(UiText.get(R.string.ui_vse_strany), false, enabled = enabled) { picker = true }
        }
        if (selected.isNotEmpty()) {
            Text(
                (if (exclude) UiText.get(R.string.ui_isklyucheno) else UiText.get(R.string.ui_dopustimo)) + BaseExitPolicy.label(selected),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
            )
        }
        SwitchRow(
            title = UiText.get(R.string.ui_isklyuchit_vybrannye_strany),
            checked = exclude,
            enabled = enabled,
            onChange = onExclude,
        )
        OutlinedTextField(
            value = intervalText,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(5)
                intervalText = digits
                digits.toIntOrNull()?.let { onCheckSeconds(BaseExitPolicy.normalizeCheckSeconds(it)) }
            },
            enabled = enabled,
            label = { Text(UiText.get(R.string.ui_interval_proverki_strany_s)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (picker) {
        ExitCountriesDialog(
            initial = selected,
            onDismiss = { picker = false },
            onApply = { value ->
                onSave(value)
                picker = false
            },
        )
    }
}

@Composable
private fun ExitCountriesDialog(
    initial: List<String>,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(initial.toSet()) }
    var query by remember { mutableStateOf("") }
    val all = remember { BaseExitPolicy.allCountries() }
    val filtered = remember(query) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) all else all.filter { it.first.lowercase(Locale.ROOT).contains(q) || it.second.lowercase(Locale.ROOT).contains(q) }
    }
    DragSheet(visible = true, onDismiss = onDismiss) { close ->
        Text(UiText.get(R.string.ui_strany_vyhoda), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(32) },
                label = { Text(UiText.get(R.string.ui_poisk_po_kodu_ili_nazvaniyu)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                UiText.get(R.string.ui_vybrano, BaseExitPolicy.label(BaseExitPolicy.parse(draft.joinToString(",")))),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered.chunked(2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { (code, name) ->
                            ProtocolChip("$code · $name", code in draft, modifier = Modifier.weight(1f)) {
                                draft = if (code in draft) draft - code else draft + code
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        ) {
            TextButton(onClick = { draft = emptySet() }) { Text(UiText.get(R.string.ui_sbrosit)) }
            TextButton(onClick = close) { Text(UiText.get(R.string.ui_otmena)) }
            TextButton(onClick = { onApply(BaseExitPolicy.serialize(draft)); close() }) {
                Text(UiText.get(R.string.ui_gotovo), fontWeight = FontWeight.Medium)
            }
        }
    }
}
