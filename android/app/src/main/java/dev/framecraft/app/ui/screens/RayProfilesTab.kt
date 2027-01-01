package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayKey
import dev.framecraft.app.xray.RaySubscription

@Composable
fun RayProfilesTab(vm: AppViewModel, onAddImport: () -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val library by vm.rayLibrary.collectAsStateWithLifecycle()
    val nodes by vm.rayNodes.collectAsStateWithLifecycle()
    val refresh by vm.xrayRefresh.collectAsStateWithLifecycle()
    val settings = cfg.settings
    var showSub by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var editSub by remember { mutableStateOf<RaySubscription?>(null) }
    val manualBalancer = RayConfig.normalizeBalancer(settings.rayBalancer) == RayConfig.BALANCER_MANUAL

    LaunchedEffect(Unit) { vm.reloadRayLibrary() }
    LaunchedEffect(settings.rayUserMode, settings.xrayMode) { vm.reloadRayLibrary() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            title = UiText.get(R.string.ui_profili_ray),
            subtitle = UiText.get(R.string.ui_podpisok_klyuchey_uzlov, library.subscriptions.size, library.keys.size, nodes.size),
            showTitle = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_podpiska),
                onClick = { showSub = true },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_klyuch),
                onClick = { showKey = true },
                modifier = Modifier.weight(1f),
            )
            RayMoreButton(
                vm = vm,
                onImportFile = onAddImport,
                modifier = Modifier.weight(1f),
            )
        }

        RayAccordionCard(
            title = UiText.get(R.string.ui_podpiski),
            summary = if (library.subscriptions.isEmpty()) UiText.get(R.string.ui_net_podpisok) else UiText.get(R.string.ui_sht, library.subscriptions.size),
        ) {
            if (library.subscriptions.isEmpty()) {
                Text(
                    UiText.get(R.string.ui_podpisok_poka_net),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            library.subscriptions.forEach { sub ->
                RaySubscriptionRow(
                    sub = sub,
                    busy = refresh.busy,
                    onEnabled = { vm.setRaySubscriptionEnabled(sub.id, it) },
                    onRefresh = { vm.refreshRaySubscription(sub.id) },
                    onEdit = { editSub = sub },
                    onRemove = { vm.removeRaySubscription(sub.id) },
                )
            }
        }

        RayAccordionCard(
            title = UiText.get(R.string.ui_klyuchi),
            summary = if (library.keys.isEmpty()) UiText.get(R.string.ui_net_klyuchey) else UiText.get(R.string.ui_sht, library.keys.size),
        ) {
            if (library.keys.isEmpty()) {
                Text(
                    UiText.get(R.string.ui_klyuchey_poka_net),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            library.keys.forEach { key ->
                RayKeyRow(
                    key = key,
                    onEnabled = { vm.setRayKeyEnabled(key.id, it) },
                    onRemove = { vm.removeRayKey(key.id) },
                )
            }
        }

        RayNodesCard(
            nodes = nodes,
            settings = settings,
            manualBalancer = manualBalancer,
            onSelect = { vm.setRaySelectedNode(it) },
            onPin = { vm.setRayAutoPinnedNode(it) },
        )
    }

    if (showSub) {
        RaySubscriptionDialog(
            onDismiss = { showSub = false },
            onAdd = { url, name, group -> vm.addRaySubscription(url, name, group) },
        )
    }
    if (showKey) {
        RayKeyDialog(
            onDismiss = { showKey = false },
            onAdd = { raw -> vm.addRayKeys(raw, "") },
        )
    }
    editSub?.let { sub ->
        RaySubscriptionEditDialog(
            sub = sub,
            onDismiss = { editSub = null },
            onSave = { name, group, interval -> vm.updateRaySubscription(sub.id, name, group, interval) },
        )
    }
}

@Composable
private fun RayKeyRow(
    key: RayKey,
    onEnabled: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                key.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                UiText.get(R.string.ui_uzlov_671ea6, key.nodeCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppSwitch(checked = key.enabled, enabled = true, onCheckedChange = onEnabled)
        TextButton(onClick = { confirmRemove = true }) { Text("…") }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(UiText.get(R.string.ui_udalit_klyuch)) },
            text = { Text(key.name, style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemove() }) { Text(UiText.get(R.string.ui_udalit)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(UiText.get(R.string.ui_otmena)) }
            },
        )
    }
}
