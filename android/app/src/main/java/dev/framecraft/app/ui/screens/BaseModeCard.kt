package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ExpandableSection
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
    onPrepareMasque: () -> Unit,
    onRunTest: () -> Unit,
) {
    val ctx = LocalContext.current
    val mode = BaseModeCatalog.normalize(settings.baseMode)
    var expanded by remember { mutableStateOf(false) }
    var warpReady by remember { mutableStateOf(false) }
    var warpAddress by remember { mutableStateOf("") }
    var masqueIdentity by remember { mutableStateOf<String?>(null) }
    var awgProfile by remember { mutableStateOf<ParsedVpnConfig?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(mode, status) {
        val identity = ModeSecrets.loadWarpIdentity(ctx)
        warpReady = identity?.isValid() == true
        warpAddress = identity?.addressV4.orEmpty()
        masqueIdentity = ModeSecrets.loadMasqueIdentity(ctx)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    val importAwg = rememberAwgImportAction(ctx, scope) { msg ->
        onStatus(msg)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    val colors = MaterialTheme.colorScheme
    fun save(mutator: (AppSettings) -> AppSettings) = vm.updateSettings(mutator)

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Режим",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(BaseModeCatalog.label(mode), style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BaseModeCatalog.options.chunked(3).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Text(
            BaseModeCatalog.option(mode).description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        when (mode) {
            BaseModeCatalog.AUTOWARP -> {
                val profile = awgProfile
                Text(
                    if (profile != null) "Профиль: ${profile.label} · ${profile.endpoint}"
                    else if (warpReady) "Ключ WARP: готов · $warpAddress"
                    else "Ключ WARP: будет получен автоматически",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (profile != null || warpReady) colors.primary else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Автоматически подбирает точку входа и обфускацию; при недоступности UDP переходит на MASQUE",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (warpReady) "Обновить ключ" else "Получить ключ",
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
            BaseModeCatalog.AETHER -> AetherModeSection(
                settings = settings,
                expanded = expanded,
                running = running,
                onToggle = { expanded = !expanded },
            )
            BaseModeCatalog.PROTON -> {
                ProtonModeSection(vm, settings, running, onStatus)
            }
            BaseModeCatalog.MASQUE -> {
                val libOk = remember { runCatching { MasqueNativeEngine.ensureLoaded() }.getOrDefault(false) }
                val ready = !masqueIdentity.isNullOrBlank()
                Text(
                    "MASQUE: ${if (libOk) "готов" else "недоступен"} · профиль: ${if (ready) "получен" else "создаётся при запуске"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (libOk) colors.primary else colors.error,
                    maxLines = 1,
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
                val split = if (settings.hybridWarpSplit) "вкл" else "выкл"
                val fallback = if (settings.hybridWarpFallback) "вкл" else "выкл"
                val youtube = if (settings.hybridYoutubeWarp) "вкл" else "выкл"
                Text(
                    "Base сразу · WARP/AWG в фоне · сервисы: $split · YouTube: $youtube · резерв: $fallback",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
                AppSecondaryButton(
                    text = if (expanded) "Скрыть настройки" else "Настройки",
                    onClick = { expanded = !expanded },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
                ExpandableSection(visible = expanded) {
                    SwitchRow(
                        title = "Автоматический переход на Авто WARP",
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
                    if (settings.hybridWarpSplit) {
                        SwitchRow(
                            title = "YouTube через WARP",
                            checked = settings.hybridYoutubeWarp,
                            enabled = !running,
                            onChange = { v -> save { it.copy(hybridYoutubeWarp = v) } },
                        )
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
            }
            BaseModeCatalog.BASE -> {
                Text(
                    "Движок Base: стратегии, Smart DNS и автоподбор",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
                AppSecondaryButton(
                    text = if (expanded) "Скрыть настройки" else "Настройки",
                    onClick = { expanded = !expanded },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BaseModeCatalog.AUTO -> {
                val last = settings.modeAutoResult.takeIf { it.isNotBlank() }
                Text(
                    if (last != null) "Прошлый выбор: ${BaseModeCatalog.label(last)}" else "Режим выбирается по проверке каналов",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
                val reason = settings.modeAutoReason.takeIf { it.isNotBlank() }
                if (reason != null) {
                    Text(
                        reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = "Проверить и выбрать",
                        onClick = onRunTest,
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
        }

        ExpandableSection(visible = expanded && mode != BaseModeCatalog.PROTON) {
            ModeAdvancedSettings(
                mode = mode,
                settings = settings,
                enabled = !running,
                showAwg = mode == BaseModeCatalog.AUTOWARP || mode == BaseModeCatalog.HYBRID,
                onSave = { save(it) },
                awgProfile = awgProfile,
                onImportAwg = importAwg,
                onClearAwg = {
                    ModeSecrets.clearAwgConfig(ctx)
                    awgProfile = null
                    onStatus("AWG-профиль сброшен")
                },
            )
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 2)
        }
    }
}
