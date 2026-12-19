package dev.framecraft.app.ui.screens

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseCatalog
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyTester
import dev.framecraft.app.base.BaseStrategyTestResult
import dev.framecraft.app.base.BaseTestCache
import dev.framecraft.app.base.BaseTestProfiles
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun BaseCatalogDialog(
    vm: AppViewModel,
    host: String,
    engineBusy: Boolean,
    onSaved: (BaseStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }
    var catalog by remember { mutableStateOf(BaseCatalog.cached(ctx)) }
    var fetching by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val results = remember { mutableStateMapOf<String, BaseStrategyTestResult>() }
    val cancel = remember { AtomicBoolean(false) }
    val profile = remember(cfg.settings.baseTestProfile, cfg.settings.baseTestDomains) {
        BaseTestProfiles.resolve(cfg.settings.baseTestProfile, cfg.settings.baseTestDomains)
    }

    fun storedResults() {
        BaseTestCache.load(ctx)
            .filter { r -> catalog.any { it.id == r.strategyId } }
            .forEach { r -> results[r.strategyId] = r }
    }

    LaunchedEffect(catalog) { storedResults() }

    fun runTest(limit: Int) {
        if (running || engineBusy || catalog.isEmpty()) return
        val list = if (limit > 0) catalog.take(limit) else catalog
        cancel.set(false)
        running = true
        progress = "Проверка ${list.size} стратегий · ${profile.label}"
        scope.launch {
            var lastProgress = System.currentTimeMillis()
            try {
                val out = withContext(Dispatchers.IO) {
                    BaseStrategyTester.testSequential(
                        context = ctx,
                        strategies = list,
                        profile = profile,
                        timeoutMs = 3500,
                        onProgress = { line ->
                            if (System.currentTimeMillis() - lastProgress > 250) {
                                lastProgress = System.currentTimeMillis()
                                main.post { progress = line }
                            }
                        },
                        isCancelled = { cancel.get() },
                    )
                }
                out.forEach { results[it.strategyId] = it }
                BaseTestCache.replaceAll(ctx, results.values.toList())
                progress = if (cancel.get()) "Отменено" else "Готово · ${out.size} проверено"
            } catch (t: Throwable) {
                progress = "Ошибка проверки: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                running = false
            }
        }
    }

    fun saveAndUse(strategy: BaseStrategy) {
        val saved = runCatching {
            BaseStrategies.saveUser(ctx, BaseStrategies.formatToml(strategy))
        }.getOrDefault(0)
        if (saved > 0) {
            val updated = runCatching {
                BaseStrategies.load(ctx).firstOrNull { it.id == strategy.id } ?: strategy
            }.getOrDefault(strategy)
            onSaved(updated)
            Toast.makeText(ctx, "Сохранено: ${strategy.label}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(ctx, "Не удалось сохранить", Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Каталог стратегий", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (catalog.isEmpty()) "Каталог пуст" else "В каталоге: ${catalog.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BaseTestProfileSelector(vm, enabled = !running && !fetching && !engineBusy)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = if (fetching) "Загрузка…" else "Обновить",
                        onClick = {
                            fetching = true
                            progress = "Загрузка каталога…"
                            scope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) { BaseCatalog.fetch(ctx) }
                                    res.onSuccess { list ->
                                        catalog = list
                                        results.clear()
                                        storedResults()
                                        progress = "Загружено: ${list.size}"
                                    }.onFailure { e ->
                                        progress = "Ошибка сети: ${e.message ?: "недоступно"}"
                                    }
                                } catch (t: Throwable) {
                                    progress = "Ошибка сети: ${t.message ?: t.javaClass.simpleName}"
                                } finally {
                                    fetching = false
                                }
                            }
                        },
                        enabled = !fetching && !running,
                        modifier = Modifier.weight(1f),
                    )
                    AppPrimaryButton(
                        text = "Быстро (5)",
                        onClick = { runTest(5) },
                        enabled = !running && !fetching && !engineBusy && catalog.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Все",
                        onClick = { runTest(0) },
                        enabled = !running && !fetching && !engineBusy && catalog.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (running) {
                    AppSecondaryButton(
                        text = "Отменить",
                        onClick = { cancel.set(true) },
                        toneError = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (engineBusy) {
                    Text("Тест недоступен во время подключения", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                if (progress.isNotBlank()) {
                    Text(progress, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2)
                }
                val ranked = catalog.sortedWith(
                    compareByDescending<BaseStrategy> { results[it.id]?.ratio ?: -1.0 }
                        .thenBy { results[it.id]?.avgMs?.takeIf { ms -> ms > 0 } ?: Long.MAX_VALUE }
                        .thenBy { results[it.id]?.oob ?: false }
                        .thenByDescending { it.weight },
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(ranked, key = { it.id }) { strategy ->
                        val result = results[strategy.id]
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (result != null) {
                                BaseTestResultView(result) { saveAndUse(strategy) }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { saveAndUse(strategy) },
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        strategy.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    Text("—", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}
