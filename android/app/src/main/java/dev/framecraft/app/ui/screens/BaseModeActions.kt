package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
            onStatus(UiText.get(R.string.ui_chtenie_profilya_awg))
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                onStatus(UiText.get(R.string.ui_fayl_ne_prochitan))
                return@launch
            }
            val fallback = uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':')
            VpnConfigParser.parse(text, fallback)
                .onSuccess { parsed ->
                    ModeSecrets.saveAwgConfig(context, parsed)
                    onStatus(UiText.get(R.string.ui_awg_profil_sohranen, parsed.label))
                }
                .onFailure { onStatus("AWG: ${it.message ?: UiText.get(R.string.ui_nevernyy_format)}") }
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
        mode == BaseModeCatalog.AUTO -> UiText.get(R.string.ui_avto)
        currentStrategy != null -> currentStrategy.label
        auto -> UiText.get(R.string.ui_avto_podbor)
        customActive -> UiText.get(R.string.ui_svoya_komanda)
        else -> UiText.get(R.string.ui_strategiya_ne_vybrana)
    }
    val subtitle = when {
        error.isNotBlank() && !running -> UiText.get(R.string.ui_oshibka_523167, error)
        !strategyRelevant -> "${BaseModeCatalog.option(mode).description} · $netLabel"
        mode == BaseModeCatalog.AUTO -> UiText.get(R.string.ui_proverka_kanalov_i_vybor_rezhima, netLabel)
        auto -> UiText.get(R.string.ui_avtovybor_strategii, netLabel)
        customActive -> UiText.get(R.string.ui_svoya_komanda_8450a2, netLabel)
        currentStrategy != null -> UiText.get(R.string.ui_strategiya_seti, netLabel)
        else -> UiText.get(R.string.ui_vyberite_strategiyu)
    }
    return BaseHeroText(title, subtitle)
}
