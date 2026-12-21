package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.StrategyOperatorCatalog
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AutopilotPanel(
    enabled: Boolean,
    onRescan: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val state by AutopilotController.state.collectAsStateWithLifecycle()
    val diagnosis = when (state.diagnosis) {
        "regional_whitelist" -> "Вероятно, ограничение провайдера: доступны локальные ресурсы"
        "all_blocked" -> "Нет доступных каналов"
        "clean" -> "Чистая сеть"
        "sni_blackhole" -> "Похоже на чёрную дыру по SNI"
        "sni_rst" -> "Сброс соединения на рукопожатии"
        "zero_eof" -> "Пустой ответ при рукопожатии"
        "tls_alert" -> "TLS alert от промежуточного узла"
        "http_redirect" -> "Переадресация HTTP-запроса"
        "16kb_shaper" -> "Ограничение скорости после 16 КБ"
        "hard_block" -> "Жёсткая блокировка"
        "offline" -> "Нет сети"
        "probing" -> "Сканирование…"
        else -> "Ожидание проверки"
    }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Автопилот",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (state.state == "probing") "проверка" else "готов",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(diagnosis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.tspuProfile.isNotBlank()) {
            Text(
                "Профиль: ${state.tspuProfile}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.genomeGeneration > 0) {
            Text(
                "Геном: поколение ${state.genomeGeneration}" + (if (state.genomeNote.isNotBlank()) " · ${state.genomeNote}" else ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (state.warpHint) {
            Text(
                "Канал нестабилен — попробуйте резервный транспорт или другой профиль",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        val operatorKey = state.tspuProfile.split("|")
            .firstOrNull { it.startsWith("op_") }
            ?.removePrefix("op_")
            .orEmpty()
        val operatorLabel = StrategyOperatorCatalog.profile(operatorKey)?.label
        if (operatorLabel != null) {
            Text(
                "Оператор: $operatorLabel",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (state.networkKey != "default") {
            Text(
                "Сеть: ${state.networkKey} · оператор: ${state.ispAsn} · в кэше: ${state.cachedTriplets}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.synthesizedArgs.isNotBlank()) {
            Text(
                state.synthesizedArgs,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 5,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppPrimaryButton(
                text = "Сканировать",
                onClick = onRescan,
                enabled = enabled && state.state != "probing",
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Копировать",
                onClick = {
                    val text = state.synthesizedArgs.ifBlank { state.tspuProfile }
                    if (text.isNotBlank()) {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("autopilot", text))
                        onMessage("Скопировано")
                    }
                },
                enabled = state.synthesizedArgs.isNotBlank(),
                modifier = Modifier.weight(1f),
            )
        }
        AppSecondaryButton(
            text = "Сбросить кэш автопилота",
            onClick = {
                AutopilotController.clearCache(ctx)
                onMessage("Кэш автопилота очищен")
            },
            enabled = state.cachedTriplets > 0 || state.synthesizedArgs.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun BaseAutopilotCard(
    vm: AppViewModel,
    running: Boolean,
    host: String,
    wifi: Boolean,
    onStrategies: (List<BaseStrategy>) -> Unit,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = Handler(Looper.getMainLooper())
    val postStatus: (String) -> Unit = { line -> mainHandler.post { onStatus(line) } }
    AutopilotPanel(
        enabled = !running,
        onRescan = {
            if (!running) {
                onStatus("Автопилот: сканирование…")
                scope.launch {
                    val picked = withContext(Dispatchers.IO) {
                        runCatching {
                            BaseEngine.pickStrategy(ctx, host) { line -> postStatus(line) }
                        }.getOrNull()
                    }
                    if (!picked.isNullOrBlank()) {
                        val loaded = BaseStrategies.load(ctx).distinctBy { it.id }
                        onStrategies(loaded)
                        val chosen = loaded.firstOrNull { it.id == picked }
                        if (chosen != null) {
                            vm.updateSettings { x ->
                                BaseSmartPicker.withStrategy(x, wifi, chosen.id).copy(baseStrategy = chosen.id, baseAuto = false)
                            }
                            onStatus("Автопилот выбрал: ${chosen.label}")
                        }
                    } else {
                        onStatus("Автопилот: подходящая стратегия не найдена")
                    }
                }
            }
        },
        onMessage = onStatus,
    )
}
