package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyTestResult
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.AppSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun baseCommandFor(ctx: Context, strategies: List<BaseStrategy>, id: String): String = when {
    id.startsWith("cmd:") -> id.removePrefix("cmd:")
    else -> strategies.firstOrNull { it.id == id }?.command ?: BaseStrategies.commandFor(ctx, id).orEmpty()
}

@Composable
fun rememberStrategyImportAction(ctx: Context, onResult: (String, Int) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                onResult(UiText.get(R.string.ui_fayl_ne_prochitan), 0)
                return@launch
            }
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    val trimmed = text.trimStart()
                    if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
                        BaseStrategies.importUserJson(ctx, text)
                    } else {
                        BaseStrategies.saveUser(ctx, text)
                    }
                }.getOrDefault(0)
            }
            onResult(if (n > 0) UiText.get(R.string.ui_importirovano, n) else UiText.get(R.string.ui_nevernyy_format_toml_json), n)
        }
    }
    return { launcher.launch(arrayOf("text/*", "application/toml", "application/octet-stream")) }
}

@Composable
fun BaseTabTestCard(
    vm: AppViewModel,
    strategy: BaseStrategy?,
    skipBuildCheck: Boolean,
    engineBusy: Boolean,
    lastResult: BaseStrategyTestResult?,
    status: String,
    onTest: () -> Unit,
    onImport: () -> Unit,
) {
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_proverka_seti),
                onClick = onTest,
                enabled = !engineBusy,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_import_toml_json),
                onClick = onImport,
                enabled = !engineBusy,
                modifier = Modifier.weight(1f),
            )
        }
        BaseStrategyTestControl(
            vm = vm,
            strategyProvider = { strategy },
            engineBusy = engineBusy,
            skipBuildCheck = skipBuildCheck,
        )
        if (lastResult != null) {
            Text(
                UiText.get(R.string.ui_poslednyaya_proverka_ms, lastResult.passed, lastResult.total, lastResult.percent, lastResult.avgMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2)
        }
    }
}

@Composable
fun BasePickerOverlay(
    show: Boolean,
    strategies: List<BaseStrategy>,
    selectedId: String,
    running: Boolean,
    onPick: (BaseStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    StrategyPickerDialog(
        strategies = strategies,
        selectedId = selectedId,
        onPick = { if (!running) onPick(it) },
        onDismiss = onDismiss,
    )
}

@Composable
fun BaseCreateOverlay(
    show: Boolean,
    vm: AppViewModel,
    host: String,
    existingCount: Int,
    engineBusy: Boolean,
    onCreate: (String) -> Boolean,
    onPickFile: () -> Unit,
    onSelectSaved: (BaseStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    StrategyCreateDialog(
        vm = vm,
        onDismiss = onDismiss,
        onCreate = onCreate,
        onPickFile = onPickFile,
        engineBusy = engineBusy,
        probeHost = host,
        existingCount = existingCount,
        onSelectSaved = onSelectSaved,
    )
}

@Composable
fun BaseDiagnosticsOverlay(report: String, onDismiss: () -> Unit) {
    if (report.isBlank()) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_diagnostika_base)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    report,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
