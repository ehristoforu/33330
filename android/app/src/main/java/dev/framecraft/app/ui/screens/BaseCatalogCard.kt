package dev.framecraft.app.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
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
import dev.framecraft.app.base.BaseCatalog
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseProbeResult
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun BaseDiagnosticsCard(
    strategy: BaseStrategy?,
    host: String,
    enabled: Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var report by remember { mutableStateOf("") }
    var reportOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Диагностика Base", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        HintText("libdesync · загрузка 24 КБ · PQ-TLS 1.8 КБ · jniGetStats")
        AppSecondaryButton(
            text = if (busy) "Проверка…" else "Проверить",
            onClick = {
                busy = true
                val target = host.ifBlank { "www.youtube.com" }
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        BaseDiagnostics.run(ctx, strategy, target, 4500)
                    }
                    report = result.text()
                    reportOk = result.ok
                    busy = false
                }
            },
            enabled = enabled && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!enabled) {
            Text(
                "Недоступно во время активного подключения другого режима",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        if (report.isNotBlank()) {
            Text(
                report,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = if (reportOk) colors.primary else colors.error,
            )
        }
    }
}

@Composable
fun BaseCatalogCard(
    engineBusy: Boolean,
    host: String,
    onSaved: (BaseStrategy) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val main = remember { Handler(Looper.getMainLooper()) }
    val cancel = remember { AtomicBoolean(false) }
    var catalog by remember { mutableStateOf(BaseCatalog.cached(ctx)) }
    var fetching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(if (catalog.isEmpty()) "" else "В кэше: ${catalog.size} стратегий")
    }
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<BaseProbeResult>>(emptyList()) }

    fun runBatch(limit: Int) {
        if (engineBusy || busy || catalog.isEmpty()) return
        val list = catalog
        val target = host.ifBlank { "www.youtube.com" }
        cancel.set(false)
        busy = true
        results = emptyList()
        progress = "Запуск последовательной проверки…"
        scope.launch {
            val out = withContext(Dispatchers.IO) {
                BaseEngine.batchPick(
                    context = ctx,
                    strategies = list,
                    quickLimit = limit,
                    host = target,
                    timeoutMs = 4500,
                    onProgress = { line -> main.post { progress = line } },
                    isCancelled = { cancel.get() },
                )
            }
            results = out
            busy = false
            val cancelled = cancel.get()
            progress = if (cancelled) "Отменено · проверено ${out.size}" else "Проверено ${out.size}"
            if (cancelled) return@launch
            val best = out.firstOrNull { it.ok } ?: return@launch
            val strategy = list.firstOrNull { it.id == best.id } ?: return@launch
            val saved = withContext(Dispatchers.IO) {
                BaseStrategies.saveUser(ctx, BaseStrategies.formatToml(strategy))
            }
            if (saved > 0) {
                onSaved(strategy)
                val pq = if (best.pqOk) "OK" else BaseDiagnostics.errorLabel(best.errorKind)
                progress = "Лучшая: ${strategy.label} · ${best.downloadedBytes} Б · PQ $pq · сохранена"
            }
        }
    }

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Каталог ByeByeDPI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        HintText("Зеркала GitHub Raw и jsDelivr · кэш · проверка последовательная (один движок 127.0.0.1:1080)")
        if (catalog.isNotEmpty()) {
            Text("В каталоге: ${catalog.size} стратегий", style = MaterialTheme.typography.bodySmall)
        }
        AppSecondaryButton(
            text = if (fetching) "Загрузка…" else "Обновить каталог",
            onClick = {
                if (fetching || busy) return@AppSecondaryButton
                fetching = true
                status = "Загрузка каталога…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) { BaseCatalog.fetch(ctx) }
                    fetching = false
                    result.onSuccess { list ->
                        catalog = list
                        results = emptyList()
                        status = "Каталог: ${list.size} стратегий"
                    }.onFailure { error ->
                        val cached = BaseCatalog.cached(ctx)
                        if (cached.isNotEmpty()) {
                            catalog = cached
                            status = "Сеть недоступна · кэш: ${cached.size} стратегий"
                        } else {
                            status = "Каталог недоступен: ${error.message ?: "ошибка сети"}"
                        }
                    }
                }
            },
            enabled = !fetching && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = "Быстро (5)",
                onClick = { runBatch(5) },
                enabled = !busy && !fetching && !engineBusy && catalog.isNotEmpty(),
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Все (${catalog.size})",
                onClick = { runBatch(0) },
                enabled = !busy && !fetching && !engineBusy && catalog.isNotEmpty(),
                modifier = Modifier.weight(1f),
            )
        }
        if (busy) {
            AppSecondaryButton(
                text = "Отменить",
                onClick = { cancel.set(true) },
                toneError = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (engineBusy) {
            Text(
                "Подбор недоступен во время активного подключения",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        if (progress.isNotBlank()) {
            Text(progress, style = MaterialTheme.typography.labelSmall, color = colors.primary)
        }
        results.filter { it.ok }.take(5).forEach { result ->
            val label = catalog.firstOrNull { it.id == result.id }?.label ?: result.id
            val pq = when {
                result.pqOk -> "OK"
                result.errorKind.isNotBlank() -> BaseDiagnostics.errorLabel(result.errorKind)
                else -> "FAIL"
            }
            Text(
                "OK · $label · ${result.downloadedBytes} Б · PQ $pq · ${result.ms} мс",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary,
                maxLines = 2,
            )
        }
    }
}
