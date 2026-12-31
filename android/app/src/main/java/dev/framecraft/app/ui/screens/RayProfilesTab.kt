package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RaySubscription
import kotlinx.coroutines.launch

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
            title = "Профили Ray",
            subtitle = "${library.subscriptions.size} подписок · ${library.keys.size} ключей · ${nodes.size} узлов",
            showTitle = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = "Подписка",
                onClick = { showSub = true },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Ключ",
                onClick = { showKey = true },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Импорт",
                onClick = onAddImport,
                modifier = Modifier.weight(1f),
            )
        }
        RayLibraryActions(vm = vm)

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Подписки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (library.subscriptions.isEmpty()) {
                Text(
                    "Добавьте свою подписку или вставьте ключ. В авторежиме используются встроенные списки и ваши подписки.",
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

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ключи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (library.keys.isEmpty()) {
                Text(
                    "Ключи работают в ручном режиме: vless, vmess, trojan, shadowsocks, hysteria2, tuic, anytls, shadowtls, wireguard.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            library.keys.forEach { key ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SwitchRow(
                        title = key.name,
                        checked = key.enabled,
                        enabled = true,
                        onChange = { vm.setRayKeyEnabled(key.id, it) },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Узлов: ${key.nodeCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        AppSecondaryButton(
                            text = "Удалить",
                            onClick = { vm.removeRayKey(key.id) },
                            height = 36.dp,
                            toneError = true,
                        )
                    }
                }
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
