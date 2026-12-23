package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText

@Composable
internal fun ProfileResolversSection(
    vm: AppViewModel,
    catalog: DnsCatalogData,
    onCatalogChange: (DnsCatalogData) -> Unit,
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val dnsProfiles = cfg.profiles.filter { it.compatibleWithMode("dns") }
    val selectedProfile = dnsProfiles.firstOrNull { it.id == DnsCatalog.selectedKeyId(ctx) }
        ?: dnsProfiles.firstOrNull { it.id == cfg.activeId }
        ?: dnsProfiles.firstOrNull()
    val initialId = DnsCatalog.selectedResolverId(ctx)
    var selectedResolverId by remember(selectedProfile?.id, catalog.resolvers.size) {
        mutableStateOf(initialId.takeIf { id -> catalog.resolvers.any { it.id == id } } ?: catalog.resolvers.firstOrNull()?.id.orEmpty())
    }
    var editResolver by remember { mutableStateOf<DnsResolverPreset?>(null) }
    var newResolver by remember { mutableStateOf(false) }

    fun choose(preset: DnsResolverPreset) {
        selectedResolverId = preset.id
        DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), preset.id)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (dnsProfiles.isEmpty()) {
            AppSectionCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                Text("DNS-профили", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                HintText("Импортируйте DNS-ключ (например soar://, cottendns://, stormdns://) — пресет резолверов создастся автоматически.")
            }
        }
        DnsResolverPanel(
            catalog = catalog,
            selectedResolverId = selectedResolverId,
            selectedProfile = selectedProfile,
            onSelect = { choose(it) },
            onAdd = { newResolver = true },
            onEdit = { editResolver = it },
            onDelete = { item ->
                val next = catalog.copy(resolvers = catalog.resolvers.filterNot { it.id == item.id })
                onCatalogChange(next)
                if (selectedResolverId == item.id) {
                    val fallback = next.resolvers.firstOrNull()
                    selectedResolverId = fallback?.id.orEmpty()
                    DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), fallback?.id.orEmpty())
                }
            },
        )
        AppSectionCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Проверка", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                if (selectedProfile == null) "Выберите DNS-профиль"
                else "Профиль: ${selectedProfile.name.ifBlank { selectedProfile.protocol }} · пресетов: ${catalog.resolvers.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HintText("Проверку резолверов и пинг профилей запускайте кнопками в шапке и во вкладке «Сканер» на экране DNS.")
        }
    }

    if (newResolver || editResolver != null) {
        val editing = editResolver
        DnsResolverDialog(
            initial = editing,
            onDismiss = { newResolver = false; editResolver = null },
            onSave = { item ->
                val next = if (editing == null) catalog.copy(resolvers = catalog.resolvers + item)
                else catalog.copy(resolvers = catalog.resolvers.map { if (it.id == item.id) item else it })
                onCatalogChange(next)
                choose(item)
                newResolver = false
                editResolver = null
            },
        )
    }
}
