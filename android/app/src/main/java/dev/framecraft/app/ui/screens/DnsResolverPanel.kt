package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun DnsResolverPanel(
    catalog: DnsCatalogData,
    selectedResolverId: String,
    selectedProfile: Profile?,
    onSelect: (DnsResolverPreset) -> Unit,
    onAdd: () -> Unit,
    onEdit: (DnsResolverPreset) -> Unit,
    onDelete: (DnsResolverPreset) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                selectedProfile?.let {
                    Text(
                        UiText.get(R.string.ui_profil_2ff390, it.name.ifBlank { it.protocol }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_rezolvery), tint = MaterialTheme.colorScheme.primary)
            }
        }
        catalog.resolvers.forEach { item ->
            val on = selectedResolverId == item.id
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ProtocolChip(item.name, on, modifier = Modifier.fillMaxWidth()) { onSelect(item) }
                    Text(
                        UiText.get(R.string.ui_serverov_9ebcae, item.servers.size, item.servers.take(3).joinToString(", ")) +
                            if (item.servers.size > 3) " …" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { onEdit(item) }) {
                    Icon(Icons.Filled.Edit, contentDescription = UiText.get(R.string.ui_izmenit))
                }
                IconButton(onClick = { onDelete(item) }) {
                    Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit))
                }
            }
        }
        AppSecondaryButton(
            text = UiText.get(R.string.ui_dobavit_spisok),
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            height = 44.dp,
            icon = Icons.Filled.Add,
        )
    }
}
