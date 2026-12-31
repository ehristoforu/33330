package dev.framecraft.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.xray.RayBatchTest
import dev.framecraft.app.xray.RayNodeCheck
import dev.framecraft.app.xray.RayNodeCheckResult
import dev.framecraft.app.xray.RayPing
import dev.framecraft.app.xray.RayPingResult
import dev.framecraft.app.xray.RayShareLink
import dev.framecraft.app.xray.XrayNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_VISIBLE_NODES = 80
private const val MAX_REAL_TEST_NODES = 15

@Composable
internal fun RayNodesCard(
    nodes: List<XrayNode>,
    settings: AppSettings,
    manualBalancer: Boolean,
    onSelect: (String) -> Unit,
    onPin: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var testMode by remember { mutableStateOf("") }
    var pings by remember { mutableStateOf<Map<String, RayPingResult>>(emptyMap()) }
    var query by remember { mutableStateOf("") }
    var infoBusy by remember { mutableStateOf(false) }
    var infoNode by remember { mutableStateOf("") }
    var infoResult by remember { mutableStateOf<RayNodeCheckResult?>(null) }
    var actionNode by remember { mutableStateOf<XrayNode?>(null) }
    var qrTitle by remember { mutableStateOf("") }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    val pinnedFingerprint = settings.rayAutoPinnedNode.trim()
    val selectedFingerprint = settings.raySelectedNode

    val filtered = remember(nodes, query) {
        val q = query.trim()
        if (q.isEmpty()) nodes
        else nodes.filter { node ->
            RayPing.nodeName(node).contains(q, ignoreCase = true) ||
                node.protocol.contains(q, ignoreCase = true) ||
                dev.framecraft.app.xray.RayConfig.engineLabel(node.engine).contains(q, ignoreCase = true) ||
                (RayPing.endpoint(node)?.first?.contains(q, ignoreCase = true) == true)
        }
    }
    val displayed = remember(filtered, pings) {
        if (pings.isEmpty()) filtered.take(MAX_VISIBLE_NODES)
        else filtered.sortedBy { pings[it.fingerprint]?.latencyMs ?: Int.MAX_VALUE }.take(MAX_VISIBLE_NODES)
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

    fun share(node: XrayNode) {
        val link = RayShareLink.link(node)
        if (link.isNullOrBlank()) {
            Toast.makeText(context, "Для этого узла ссылка недоступна", Toast.LENGTH_SHORT).show()
            return
        }
        qrTitle = RayPing.nodeName(node)
        qrPayload = link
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
            val pinned = pinnedFingerprint.isNotEmpty() &&
                (node.fingerprint == pinnedFingerprint || node.originFingerprint == pinnedFingerprint)
            RayNodeRow(
                node = node,
                ping = pings[node.fingerprint],
                pinging = testMode.isNotEmpty() && pings[node.fingerprint] == null,
                selected = manualBalancer && rayNodeSelected(node, selectedFingerprint),
                selectable = manualBalancer,
                onClick = { onSelect(node.fingerprint) },
                onActions = { actionNode = node },
                pinned = pinned,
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

    actionNode?.let { node ->
        val pinned = pinnedFingerprint.isNotEmpty() &&
            (node.fingerprint == pinnedFingerprint || node.originFingerprint == pinnedFingerprint)
        RayNodeActionsDialog(
            node = node,
            manual = manualBalancer,
            pinned = pinned,
            onSelect = {
                onSelect(node.fingerprint)
                actionNode = null
            },
            onPin = {
                val current = node.originFingerprint.ifBlank { node.fingerprint }
                onPin(if (pinned) "" else current)
                actionNode = null
            },
            onInfo = {
                actionNode = null
                runInfo(node)
            },
            onShare = {
                actionNode = null
                share(node)
            },
            onDismiss = { actionNode = null },
        )
    }

    infoResult?.let { result ->
        RayNodeInfoDialog(infoNode, result) { infoResult = null }
    }

    qrPayload?.let { payload ->
        QrCodeDialog(
            title = qrTitle.ifBlank { "Узел Ray" },
            payload = payload,
            onCopy = { copyText(context, payload, "Ссылка скопирована") },
            onDismiss = { qrPayload = null },
        )
    }
}
