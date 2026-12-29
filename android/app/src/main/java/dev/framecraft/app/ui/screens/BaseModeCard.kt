package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import android.os.Handler
import android.os.Looper
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.connect.WarpScanner
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ExpandableSection
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var warpIdentity by remember { mutableStateOf<WarpIdentity?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableStateOf(0) }
    var scannedBest by remember { mutableStateOf("") }
    var scannedRtt by remember { mutableStateOf(0L) }
    var scanPhase by remember { mutableStateOf("") }
    var scanProfile by remember { mutableStateOf("") }
    var scanCompleted by remember { mutableStateOf(0) }
    var scanTotal by remember { mutableStateOf(0) }
    var scanFound by remember { mutableStateOf(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var masqueIdentity by remember { mutableStateOf<String?>(null) }
    var awgProfile by remember { mutableStateOf<ParsedVpnConfig?>(null) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(mode, status) {
        val identity = ModeSecrets.loadWarpIdentity(ctx)
        warpIdentity = identity
        warpReady = identity?.isValid() == true
        warpAddress = identity?.addressV4.orEmpty()
        val stored = WarpEndpoints.load(ctx)
        scannedCount = stored.size
        scannedBest = stored.firstOrNull().orEmpty()
        masqueIdentity = ModeSecrets.loadMasqueIdentity(ctx)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    LaunchedEffect(mode) { expanded = false }
    val importAwg = rememberAwgImportAction(ctx, scope) { msg ->
        onStatus(msg)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    fun save(mutator: (AppSettings) -> AppSettings) = vm.updateSettings(mutator)
    fun select(key: String) {
        if (mode == key) return
        val opt = BaseModeCatalog.option(key)
        save { it.copy(baseMode = key) }
        onStatus("Режим: ${opt.label}")
    }

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Режим",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                BaseModeCatalog.label(mode),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val rows = listOf(
                listOf(BaseModeCatalog.BASE, BaseModeCatalog.AUTO, BaseModeCatalog.HYBRID),
                listOf(BaseModeCatalog.AUTOWARP, BaseModeCatalog.MASQUE, BaseModeCatalog.AETHER),
                listOf(BaseModeCatalog.PROTON),
            )
            rows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { key ->
                        val selected = mode == key
                        val label = BaseModeCatalog.label(key)
                        if (row.size == 1) {
                            ProtocolChip(
                                label = label,
                                selected = selected,
                                enabled = !running,
                                modifier = Modifier.fillMaxWidth(),
                            ) { select(key) }
                        } else {
                            ProtocolChip(
                                label = label,
                                selected = selected,
                                enabled = !running,
                                modifier = Modifier.weight(1f),
                            ) { select(key) }
                        }
                    }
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
                    when {
                        profile != null -> "Профиль: ${profile.label} · ${profile.endpoint}"
                        warpReady -> "Ключ WARP готов · $warpAddress"
                        else -> "Ключ WARP создаётся при подключении"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (profile != null || warpReady) colors.primary else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                AppPrimaryButton(
                    text = if (warpReady) "Обновить ключ WARP" else "Получить ключ WARP",
                    onClick = onEnrollWarp,
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
                val scanLine = when {
                    scanBusy -> "Проверка точек WARP…"
                    scannedCount > 0 && scannedRtt > 0L -> "Лучшая точка: $scannedBest · $scannedRtt мс"
                    scannedCount > 0 -> "Лучшая точка: $scannedBest"
                    else -> "Точки WARP ещё не проверялись"
                }
                Text(
                    scanLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (scannedCount > 0) colors.primary else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (scanBusy) {
                    if (scanTotal > 0) {
                        LinearProgressIndicator(
                            progress = { (scanCompleted.toFloat() / scanTotal.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    val phaseLabel = when (scanPhase) {
                        "mask" -> "Подбор маски I1"
                        "ports" -> "Поиск портов"
                        "verify" -> "Проверка точек"
                        else -> "Сканирование"
                    }
                    Text(
                        buildString {
                            append(phaseLabel)
                            if (scanPhase == "mask" && scanProfile.isNotBlank()) append(" · $scanProfile")
                            if (scanTotal > 0) append(" · $scanCompleted / $scanTotal")
                            if (scanFound > 0) append(" · найдено $scanFound")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AppSecondaryButton(
                    text = when {
                        scanBusy -> "Сканирование…"
                        scannedCount > 0 -> "Перепроверить точки"
                        else -> "Подобрать быстрые точки"
                    },
                    onClick = {
                        val identity = (warpIdentity ?: ModeSecrets.loadWarpIdentity(ctx))?.takeIf { it.isValid() }
                        if (identity == null) {
                            onStatus("WARP: сначала получите ключ")
                        } else if (!scanBusy) {
                            scanBusy = true
                            scanPhase = ""
                            scanProfile = ""
                            scanCompleted = 0
                            scanTotal = 0
                            scanFound = 0
                            onStatus("WARP: проверка точек…")
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    WarpScanner.scan(ctx, identity) { progress ->
                                        mainHandler.post {
                                            scanPhase = progress.phase
                                            scanProfile = progress.profile
                                            scanCompleted = progress.completed
                                            scanTotal = progress.total
                                            scanFound = progress.found
                                        }
                                    }
                                }
                                scanBusy = false
                                scanPhase = ""
                                scanProfile = ""
                                scanCompleted = 0
                                scanTotal = 0
                                result.fold(
                                    onSuccess = { found ->
                                        val stored = WarpEndpoints.load(ctx)
                                        scannedCount = stored.size
                                        scannedBest = stored.firstOrNull() ?: found.firstOrNull()?.endpoint.orEmpty()
                                        scannedRtt = found.firstOrNull()?.avgRttMs ?: 0L
                                        val message = if (found.isEmpty()) {
                                            "WARP: точки не ответили"
                                        } else {
                                            "WARP: найдено ${found.size} · ${found.first().endpoint} · ${found.first().avgRttMs} мс"
                                        }
                                        onStatus(message)
                                        vm.notify(message)
                                    },
                                    onFailure = { error ->
                                        val message = "WARP: ${error.message ?: "сканирование не удалось"}"
                                        onStatus(message)
                                        vm.notify(message)
                                    },
                                )
                            }
                        }
                    },
                    enabled = !running && !scanBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BaseModeCatalog.AETHER -> AetherModeSection(settings = settings)
            BaseModeCatalog.PROTON -> ProtonModeSection(
                vm = vm,
                settings = settings,
                running = running,
                onStatus = onStatus,
            )
            BaseModeCatalog.MASQUE -> {
                val libOk = remember { runCatching { MasqueNativeEngine.ensureLoaded() }.getOrDefault(false) }
                val ready = !masqueIdentity.isNullOrBlank()
                Text(
                    "MASQUE: ${if (libOk) "готов" else "не работает"} · профиль: ${if (ready) "готов" else "создаётся при подключении"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (libOk) colors.primary else colors.error,
                    maxLines = 2,
                )
                AppPrimaryButton(
                    text = if (ready) "Профиль готов" else "Подготовить профиль",
                    onClick = onPrepareMasque,
                    enabled = !running && libOk,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BaseModeCatalog.HYBRID -> {
                Text(
                    "WARP в фоне · сервисы: ${if (settings.hybridWarpSplit) "вкл" else "выкл"} · " +
                        "YouTube: ${if (settings.hybridYoutubeWarp) "вкл" else "выкл"} · " +
                        "резерв: ${if (settings.hybridWarpFallback) "вкл" else "выкл"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            BaseModeCatalog.AUTO -> {
                val last = settings.modeAutoResult.takeIf { it.isNotBlank() }
                Text(
                    if (last != null) "Прошлый выбор: ${BaseModeCatalog.label(last)}" else "Режим выбирается по проверке каналов",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
                AppPrimaryButton(
                    text = "Проверить и выбрать",
                    onClick = onRunTest,
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BaseModeCatalog.BASE -> {
                Text(
                    "Движок Base: стратегии, DNS и автоподбор",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }

        AppSecondaryButton(
            text = if (expanded) "Свернуть настройки" else "Настройки",
            onClick = { expanded = !expanded },
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        ExpandableSection(visible = expanded) {
            if (mode == BaseModeCatalog.PROTON) {
                ProtonModeSettings(vm = vm, settings = settings, enabled = !running)
            } else {
                ModeAdvancedSettings(
                    mode = mode,
                    settings = settings,
                    enabled = !running,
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
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 2)
        }
    }
}
