package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine

@Composable
fun BaseModeCard(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    status: String,
    onStatus: (String) -> Unit,
    onEnrollWarp: () -> Unit,
    onImportAwg: () -> Unit,
    onClearAwg: () -> Unit,
    onPrepareMasque: () -> Unit,
    onRunTest: () -> Unit,
) {
    val ctx = LocalContext.current
    val mode = BaseModeCatalog.normalize(settings.baseMode)
    var expanded by remember { mutableStateOf(false) }
    var warpIdentity by remember { mutableStateOf<WarpIdentity?>(null) }
    var customAwg by remember { mutableStateOf<ParsedVpnConfig?>(null) }
    var masqueIdentity by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(mode, status) {
        warpIdentity = ModeSecrets.loadWarpIdentity(ctx)
        customAwg = ModeSecrets.loadAwgConfig(ctx)
        masqueIdentity = ModeSecrets.loadMasqueIdentity(ctx)
    }
    val colors = MaterialTheme.colorScheme
    fun save(mutator: (AppSettings) -> AppSettings) = vm.updateSettings(mutator)

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Режим", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(BaseModeCatalog.label(mode), style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
        val options = BaseModeCatalog.options
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.chunked(3).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { opt ->
                        ProtocolChip(
                            label = opt.label,
                            selected = mode == opt.key,
                            enabled = !running,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (mode != opt.key) {
                                save { it.copy(baseMode = opt.key) }
                                onStatus("Режим: ${opt.label}")
                            }
                        }
                    }
                    repeat(3 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Text(BaseModeCatalog.option(mode).description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

        when (mode) {
            BaseModeCatalog.WARP -> {
                val ready = warpIdentity?.isValid() == true
                Text(
                    if (ready) "Ключ WARP: получен · ${warpIdentity?.addressV4.orEmpty()}" else "Ключ WARP: ещё не получен",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ready) colors.primary else colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (ready) "Обновить ключ" else "Получить ключ",
                        onClick = onEnrollWarp,
                        enabled = !running,
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = if (expanded) "Скрыть" else "Настройки",
                        onClick = { expanded = !expanded },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            BaseModeCatalog.AWG -> {
                val custom = customAwg
                Text(
                    if (custom != null) "Профиль AWG: ${custom.label} · ${custom.endpoint}" else "Профиль AWG: WARP-ключ и маскировка",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (custom != null) colors.primary else colors.onSurfaceVariant,
                    maxLines = 2,
                )
                if (warpIdentity?.isValid() != true && custom == null) {
                    Text("Для режима AWG сначала получите ключ WARP или импортируйте .conf", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (custom != null) "Заменить .conf" else "Импорт .conf",
                        onClick = onImportAwg,
                        enabled = !running,
                        modifier = Modifier.weight(1f),
                    )
                    if (custom != null) {
                        AppSecondaryButton(
                            text = "Сбросить",
                            onClick = { onClearAwg(); customAwg = null },
                            enabled = !running,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        AppSecondaryButton(
                            text = if (warpIdentity?.isValid() == true) "Ключ готов" else "Получить ключ",
                            onClick = onEnrollWarp,
                            enabled = !running,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                AppSecondaryButton(
                    text = if (expanded) "Скрыть настройки" else "Настройки маскировки",
                    onClick = { expanded = !expanded },
                    enabled = !running && custom == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BaseModeCatalog.MASQUE -> {
                val libOk = remember { runCatching { MasqueNativeEngine.ensureLoaded() }.getOrDefault(false) }
                val ready = !masqueIdentity.isNullOrBlank()
                Text(
                    "Библиотека MASQUE: ${if (libOk) "готова" else "недоступна"} · профиль: ${if (ready) "получен" else "будет создан при запуске"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (libOk) colors.primary else colors.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (ready) "Профиль готов" else "Подготовить",
                        onClick = onPrepareMasque,
                        enabled = !running && libOk,
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = if (expanded) "Скрыть" else "Настройки",
                        onClick = { expanded = !expanded },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            BaseModeCatalog.HYBRID -> {
                SwitchRow(
                    title = "Автоматический переход на WARP",
                    checked = settings.hybridWarpFallback,
                    enabled = !running,
                    onChange = { v -> save { it.copy(hybridWarpFallback = v) } },
                )
                SwitchRow(
                    title = "Выбранные сервисы через WARP",
                    checked = settings.hybridWarpSplit,
                    enabled = !running,
                    onChange = { v -> save { it.copy(hybridWarpSplit = v) } },
                )
                AppSecondaryButton(
                    text = if (expanded) "Скрыть настройки" else "Настройки разделения",
                    onClick = { expanded = !expanded },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (expanded && settings.hybridWarpSplit) {
                    OutlinedTextField(
                        value = settings.hybridSplitDomains,
                        onValueChange = { v -> save { it.copy(hybridSplitDomains = v.take(1024)) } },
                        enabled = !running,
                        label = { Text("Через WARP (домены через запятую)") },
                        singleLine = false,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = settings.hybridBypassDomains,
                        onValueChange = { v -> save { it.copy(hybridBypassDomains = v.take(1024)) } },
                        enabled = !running,
                        label = { Text("Напрямую (домены через запятую)") },
                        singleLine = false,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            BaseModeCatalog.AUTO -> {
                val last = settings.modeAutoResult.takeIf { it.isNotBlank() }
                Text(
                    if (last != null) "Прошлый выбор: ${BaseModeCatalog.label(last)}" else "Режим определяется проверкой каналов",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                AppSecondaryButton(text = "Проверить и выбрать", onClick = onRunTest, enabled = !running, modifier = Modifier.fillMaxWidth())
            }
        }

        if (expanded && mode in setOf(BaseModeCatalog.WARP, BaseModeCatalog.AWG, BaseModeCatalog.MASQUE)) {
            ModeAdvancedSettings(
                mode = mode,
                settings = settings,
                enabled = !running,
                showAwg = customAwg == null,
                onSave = { save(it) },
            )
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 2)
        }
    }
}
