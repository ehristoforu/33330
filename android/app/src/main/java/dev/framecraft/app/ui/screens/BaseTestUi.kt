package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseDomainResult
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyTester
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.BaseTestProfiles
import dev.framecraft.app.base.BaseStrategyTestResult
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.ExpandableSection
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseTestProfileSelector(
    vm: AppViewModel,
    enabled: Boolean = true,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val s = cfg.settings
    val selected = s.baseTestProfile.ifBlank { BaseTestProfiles.ID_QUICK }
    var customText by remember(s.baseTestDomains) { mutableStateOf(s.baseTestDomains.joinToString("\n")) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(BaseTestProfiles.QUICK, BaseTestProfiles.YOUTUBE, BaseTestProfiles.FULL).forEach { p ->
                ProtocolChip(
                    p.label,
                    selected == p.id,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { vm.updateSettings { it.copy(baseTestProfile = p.id) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ProtocolChip(
                UiText.get(R.string.ui_svoy_do, BaseTestProfiles.MAX_CUSTOM),
                selected == BaseTestProfiles.ID_CUSTOM,
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) { vm.updateSettings { it.copy(baseTestProfile = BaseTestProfiles.ID_CUSTOM) } }
        }
        if (selected == BaseTestProfiles.ID_CUSTOM) {
            OutlinedTextField(
                value = customText,
                onValueChange = { customText = it },
                enabled = enabled,
                label = { Text(UiText.get(R.string.ui_domeny_po_odnomu_v_stroke)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4,
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_sohranit_domeny),
                onClick = {
                    val hosts = customText.split('\n', ',', ' ', ';')
                        .mapNotNull { BaseTestProfiles.normalizeHost(it) }
                        .distinct()
                        .take(BaseTestProfiles.MAX_CUSTOM)
                    customText = hosts.joinToString("\n")
                    vm.updateSettings { it.copy(baseTestProfile = BaseTestProfiles.ID_CUSTOM, baseTestDomains = hosts) }
                    vm.notify(UiText.get(R.string.ui_sohraneno_domenov, hosts.size))
                },
                enabled = enabled && customText.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun BaseTestResultView(
    result: BaseStrategyTestResult,
    onSelect: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    var expanded by remember(result.strategyId, result.atMs) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    result.strategyLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    UiText.get(R.string.ui_ms_b486b3, result.passed, result.total, result.percent, result.avgMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (result.ok) colors.primary else colors.onSurfaceVariant,
                )
            }
            ProtocolChip(
                if (expanded) UiText.get(R.string.ui_svernut) else UiText.get(R.string.ui_detali, result.passed, result.total),
                expanded,
            ) { expanded = !expanded }
        }
        ExpandableSection(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                result.domains.forEach { d ->
                    DomainLine(d)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_kopirovat_otchet),
                        onClick = {
                            copyToClipboard(ctx, "FrameCraft Base Test", BaseStrategyTester.report(result))
                            Toast.makeText(ctx, UiText.get(R.string.ui_otchet_skopirovan), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (onSelect != null) {
                        AppPrimaryButton(
                            text = UiText.get(R.string.ui_vybrat),
                            onClick = onSelect,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DomainLine(d: BaseDomainResult) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = "${d.domain} · ${BaseStrategyTester.domainLine(d)}",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = if (d.ok) colors.primary else colors.error,
        maxLines = 1,
    )
}

fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun BaseStrategyTestControl(
    vm: AppViewModel,
    strategyProvider: () -> BaseStrategy?,
    engineBusy: Boolean,
    skipBuildCheck: Boolean = false,
    onResult: ((BaseStrategyTestResult) -> Unit)? = null,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<BaseStrategyTestResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val profile = remember(cfg.settings.baseTestProfile, cfg.settings.baseTestDomains) {
        BaseTestProfiles.resolve(cfg.settings.baseTestProfile, cfg.settings.baseTestDomains)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(UiText.get(R.string.ui_proverka_po_domenam), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BaseTestProfileSelector(vm, enabled = !running && !engineBusy)
        AppPrimaryButton(
            text = if (running) UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_proverit_17ab4b, profile.label),
            onClick = {
                val strategy = strategyProvider()
                if (strategy == null) {
                    vm.notify(if (skipBuildCheck) UiText.get(R.string.ui_nekorrektnaya_strategiya) else UiText.get(R.string.ui_proverte_argumenty_strategii))
                    return@AppPrimaryButton
                }
                running = true
                progress = UiText.get(R.string.ui_proverka_domenov, profile.hosts.size)
                scope.launch {
                    try {
                        val res = withContext(Dispatchers.IO) {
                            BaseStrategyTester.test(ctx, strategy, profile, timeoutMs = 3500)
                                .also { BaseTestCache.save(ctx, it) }
                        }
                        result = res
                        onResult?.invoke(res)
                        progress = ""
                    } catch (t: Throwable) {
                        progress = UiText.get(R.string.ui_oshibka_proverki, t.message ?: t.javaClass.simpleName)
                    } finally {
                        running = false
                    }
                }
            },
            enabled = !running && !engineBusy,
            modifier = Modifier.fillMaxWidth(),
        )
        if (progress.isNotBlank()) {
            Text(progress, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2)
        }
        result?.let { BaseTestResultView(it) }
    }
}
