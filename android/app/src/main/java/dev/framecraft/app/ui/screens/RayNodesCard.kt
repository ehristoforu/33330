package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.os.Handler
import android.os.Looper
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
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.xray.RayDelayTest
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
        val main = Handler(Looper.getMainLooper())
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                if (mode == "real") {
                    RayDelayTest.testAll(
                        context.applicationContext,
                        targets,
                        concurrency = 4,
                        onResult = { result ->
                            val mapped = RayPingResult(result.fingerprint, latencyMs = result.latencyMs, error = result.error)
                            main.post { pings = pings + (mapped.fingerprint to mapped) }
                        },
                    ).map {
                        RayPingResult(it.fingerprint, latencyMs = it.latencyMs, error = it.error)
                    }
                } else {
                    RayPing.pingAll(targets, timeoutMs = 3_000, concurrency = 12)
                }
            }
            pings = pings + results.associateBy { it.fingerprint }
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
            Toast.makeText(context, UiText.get(R.string.ui_dlya_etogo_uzla_ssylka_nedostupna), Toast.LENGTH_SHORT).show()
            return
        }
        qrTitle = RayPing.nodeName(node)
        qrPayload = link
    }

    RayAccordionCard(
        title = UiText.get(R.string.ui_uzly_ed98ce),
        summary = if (nodes.isEmpty()) UiText.get(R.string.ui_net_uzlov) else UiText.get(R.string.ui_sht, nodes.size),
        initiallyExpanded = true,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    infoBusy -> UiText.get(R.string.ui_proverka_e0c5b9, infoNode)
                    testMode == "tcp" -> UiText.get(R.string.ui_tcp_proverka)
                    testMode == "real" -> UiText.get(R.string.ui_proverka_cherez_uzel)
                    manualBalancer -> UiText.get(R.string.ui_vyberite_uzel)
                    else -> UiText.get(R.string.ui_proverka_uzlov)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            AppSecondaryButton(
                text = if (testMode == "tcp") "TCP…" else "TCP",
                onClick = { runTest("tcp") },
                enabled = filtered.isNotEmpty() && testMode.isEmpty() && !infoBusy,
                height = 36.dp,
            )
            AppSecondaryButton(
                text = if (testMode == "real") UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_proverit),
                onClick = { runTest("real") },
                enabled = filtered.isNotEmpty() && testMode.isEmpty() && !infoBusy,
                height = 36.dp,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(UiText.get(R.string.ui_poisk_po_imeni_protokolu_adresu)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (displayed.isEmpty()) {
            Text(
                if (query.isBlank()) UiText.get(R.string.ui_uzlov_poka_net_obnovite_podpiski) else UiText.get(R.string.ui_nichego_ne_naydeno_1f595d),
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
                UiText.get(R.string.ui_pokazano_iz, displayed.size, nodes.size),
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
            title = qrTitle.ifBlank { UiText.get(R.string.ui_uzel_ray) },
            payload = payload,
            onCopy = { copyText(context, payload, UiText.get(R.string.ui_ssylka_skopirovana)) },
            onDismiss = { qrPayload = null },
        )
    }
}
