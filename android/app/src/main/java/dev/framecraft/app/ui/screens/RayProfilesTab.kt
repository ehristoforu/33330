package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.ui.platform.LocalContext
import dev.framecraft.app.xray.RayBatchTest
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayNodeCheck
import dev.framecraft.app.xray.RayNodeCheckResult
import dev.framecraft.app.xray.RayPing
import dev.framecraft.app.xray.RayPingResult
import dev.framecraft.app.xray.RaySubscription
import dev.framecraft.app.xray.XrayNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_VISIBLE_NODES = 80
private const val MAX_REAL_TEST_NODES = 15

@Composable
fun RayProfilesTab(vm: AppViewModel, onAddImport: () -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val library by vm.rayLibrary.collectAsStateWithLifecycle()
    val nodes by vm.rayNodes.collectAsStateWithLifecycle()
    val refresh by vm.xrayRefresh.collectAsStateWithLifecycle()
    val settings = cfg.settings
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showSub by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var testMode by remember { mutableStateOf("") }
    var pings by remember { mutableStateOf<Map<String, RayPingResult>>(emptyMap()) }
    var editSub by remember { mutableStateOf<RaySubscription?>(null) }
    var query by remember { mutableStateOf("") }
    var infoBusy by remember { mutableStateOf(false) }
    var infoNode by remember { mutableStateOf("") }
    var infoResult by remember { mutableStateOf<RayNodeCheckResult?>(null) }
    val manualBalancer = RayConfig.normalizeBalancer(settings.rayBalancer) == RayConfig.BALANCER_MANUAL

    LaunchedEffect(Unit) { vm.reloadRayLibrary() }
    LaunchedEffect(settings.rayUserMode, settings.xrayMode) { vm.reloadRayLibrary() }

    val filtered = remember(nodes, query) {
        val q = query.trim()
        if (q.isEmpty()) nodes
        else nodes.filter { node ->
            RayPing.nodeName(node).contains(q, ignoreCase = true) ||
                node.protocol.contains(q, ignoreCase = true) ||
                RayConfig.engineLabel(node.engine).contains(q, ignoreCase = true) ||
                (RayPing.endpoint(node)?.first?.contains(q, ignoreCase = true) == true)
        }
    }
    val displayed = remember(filtered, pings) {
        if (pings.isEmpty()) filtered.take(MAX_VISIBLE_NODES)
        else filtered.sortedBy { pings[it.fingerprint]?.latencyMs ?: Int.MAX_VALUE }.take(MAX_VISIBLE_NODES)
    }

    fun runInfo(node: XrayNode) {
        if (infoBusy) return
        infoBusy = true
        infoNode = RayPing.nodeName(node)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                RayNodeCheck.check(context.applicationContext, node)
            }
            infoBusy = false
            infoResult = result
        }
    }

    fun runTest(mode: String) {
        if (testMode.isNotEmpty()) return
        val limit = if (mode == "real") MAX_REAL_TEST_NODES else MAX_VISIBLE_NODES
        val targets = filtered.take(limit)
        if (targets.isEmpty()) return
        testMode = mode
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                if (mode == "real") {
                    RayBatchTest.testBatch(context.applicationContext, targets).map {
                        RayPingResult(it.fingerprint, latencyMs = it.latencyMs, error = it.error)
                    }
                } else {
                    RayPing.pingAll(targets)
                }
            }
            pings = results.associateBy { it.fingerprint }
            testMode = ""
        }
    }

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

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Узлы",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppSecondaryButton(
                        text = if (testMode == "tcp") "TCP…" else "TCP",
                        onClick = { runTest("tcp") },
                        enabled = filtered.isNotEmpty() && testMode.isEmpty(),
                        height = 36.dp,
                    )
                    AppSecondaryButton(
                        text = if (testMode == "real") "Тест…" else "Тест",
                        onClick = { runTest("real") },
                        enabled = filtered.isNotEmpty() && testMode.isEmpty(),
                        height = 36.dp,
                    )
                }
            }
            Text(
                when {
                    infoBusy -> "Проверка $infoNode: задержка, выход, скорость…"
                    manualBalancer -> "Выберите узел для ручного балансировщика. Тест — реальный запрос через узел (до $MAX_REAL_TEST_NODES за раз)."
                    else -> "Активные узлы текущего режима. TCP — доступность сервера, Тест — реальный запрос через узел (до $MAX_REAL_TEST_NODES за раз)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Поиск по имени, протоколу, адресу") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (displayed.isEmpty()) {
                Text(
                    if (query.isBlank()) "Узлов пока нет: обновите подписки." else "Ничего не найдено.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            displayed.forEach { node ->
                RayNodeRow(
                    node = node,
                    ping = pings[node.fingerprint],
                    pinging = testMode.isNotEmpty() && pings[node.fingerprint] == null,
                    selected = manualBalancer && rayNodeSelected(node, settings.raySelectedNode),
                    selectable = manualBalancer,
                    onClick = { vm.setRaySelectedNode(node.fingerprint) },
                    onInfo = { runInfo(node) },
                )
            }
            if (nodes.size > displayed.size) {
                Text(
                    "Показано ${displayed.size} из ${nodes.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
    infoResult?.let { result ->
        RayNodeInfoDialog(infoNode, result) { infoResult = null }
    }
    editSub?.let { sub ->
        RaySubscriptionEditDialog(
            sub = sub,
            onDismiss = { editSub = null },
            onSave = { name, group, interval -> vm.updateRaySubscription(sub.id, name, group, interval) },
        )
    }
}
