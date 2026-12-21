package dev.framecraft.app.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.VpnConfigParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun rememberAwgImportAction(
    context: Context,
    scope: CoroutineScope,
    onStatus: (String) -> Unit,
): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            onStatus("Чтение профиля AWG…")
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                onStatus("Файл не прочитан")
                return@launch
            }
            val fallback = uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':')
            VpnConfigParser.parse(text, fallback)
                .onSuccess { parsed ->
                    ModeSecrets.saveAwgConfig(context, parsed)
                    onStatus("AWG-профиль сохранён: ${parsed.label}")
                }
                .onFailure { onStatus("AWG: ${it.message ?: "неверный формат"}") }
        }
    }
    return { launcher.launch(arrayOf("text/*", "application/octet-stream")) }
}

data class BaseHeroText(
    val title: String,
    val subtitle: String,
)

fun baseCurrentMeta(currentStrategy: BaseStrategy?, customActive: Boolean, custom: String): String = buildString {
    if (currentStrategy != null) {
        if (currentStrategy.description.isNotBlank()) append(currentStrategy.description)
        if (currentStrategy.tags.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append(currentStrategy.tags.filterNot { it.startsWith("template:") }.joinToString(" "))
        }
    } else if (customActive) {
        append(custom)
    }
}

fun baseHeroText(
    strategyRelevant: Boolean,
    mode: String,
    netLabel: String,
    currentStrategy: BaseStrategy?,
    auto: Boolean,
    customActive: Boolean,
    error: String,
    running: Boolean,
): BaseHeroText {
    val title = when {
        !strategyRelevant -> BaseModeCatalog.label(mode)
        mode == BaseModeCatalog.AUTO -> "Авто"
        currentStrategy != null -> currentStrategy.label
        auto -> "Авто-подбор"
        customActive -> "Своя команда"
        else -> "Стратегия не выбрана"
    }
    val subtitle = when {
        error.isNotBlank() && !running -> "Ошибка: $error"
        !strategyRelevant -> "${BaseModeCatalog.option(mode).description} · $netLabel"
        mode == BaseModeCatalog.AUTO -> "Проверка каналов и выбор режима · $netLabel"
        auto -> "Автовыбор стратегии · $netLabel"
        customActive -> "Своя команда · $netLabel"
        currentStrategy != null -> "Стратегия сети «$netLabel»"
        else -> "Выберите стратегию"
    }
    return BaseHeroText(title, subtitle)
}
