package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tor.EXIT_COUNTRIES
import dev.framecraft.app.tor.exitCountryByCode
import dev.framecraft.app.tor.normalizeExitCode
import dev.framecraft.app.ui.components.DragSheet
import dev.framecraft.app.ui.components.countryName

fun exitCountryLabel(code: String): String {
    val c = normalizeExitCode(code) ?: return UiText.get(R.string.ui_mir_avto)
    val name = exitCountryByCode(c)?.name ?: countryName(c)
    return "$name ($c)"
}

@Composable
internal fun ExitCountryDialog(
    current: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val selected = normalizeExitCode(current)
    val list = remember(query) {
        val q = query.trim().lowercase()
        EXIT_COUNTRIES.filter {
            q.isBlank() || it.name.lowercase().contains(q) || it.code.lowercase().contains(q)
        }
    }
    DragSheet(visible = true, onDismiss = onDismiss) { close ->
        Text(UiText.get(R.string.ui_vyhodnaya_strana), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            query,
            { query = it },
            label = { Text(UiText.get(R.string.ui_poisk)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(Modifier.heightIn(max = 430.dp)) {
            CountryRow(
                flag = "ALL",
                title = UiText.get(R.string.ui_mir_avto),
                subtitle = UiText.get(R.string.ui_lyubaya_strana_vyhoda),
                selected = selected == null,
                onClick = { onPick(""); close() },
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                items(list, key = { it.code }) { c ->
                    CountryRow(
                        flag = c.code,
                        title = c.name,
                        subtitle = c.code,
                        selected = selected == c.code,
                        onClick = { onPick(c.code.lowercase()); close() },
                    )
                }
            }
        }
    }
}

@Composable
private fun CountryRow(
    flag: String,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tactileClick(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            flag,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(32.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = UiText.get(R.string.ui_vybrano_c8775d),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
