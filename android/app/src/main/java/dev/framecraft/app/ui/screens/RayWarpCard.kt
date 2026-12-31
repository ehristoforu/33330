package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpBackgroundScan
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpScanResult
import dev.framecraft.app.connect.WarpScanner
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RayWarpCard(
    settings: AppSettings,
    enabled: Boolean,
    onBackgroundScan: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val stored = remember(scanning) { WarpEndpoints.load(context) }

    fun scanNow() {
        if (scanning) return
        scanning = true
        status = "Сканирование точек WARP…"
        scope.launch {
            val result: Result<List<WarpScanResult>> = withContext(Dispatchers.IO) {
                try {
                    val identity = ModeSecrets.loadWarpIdentity(context)?.takeIf { it.isValid() }
                        ?: WarpEngine.enroll(context).getOrThrow().also { ModeSecrets.saveWarpIdentity(context, it) }
                    WarpScanner.scan(context, identity)
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
            scanning = false
            status = result.fold(
                onSuccess = { list ->
                    val best = list.firstOrNull()
                    if (best != null) "Найдено ${list.size} · лучше ${best.endpoint} (${best.avgRttMs} мс)" else "Рабочие точки не найдены"
                },
                onFailure = { error -> "Ошибка: ${error.message ?: "сканирование не удалось"}" },
            )
        }
    }

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Точки WARP", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        SwitchRow(
            title = "Фоновый подбор точек",
            checked = settings.warpBackgroundScan,
            enabled = enabled,
            onChange = { value ->
                onBackgroundScan(value)
                if (value) WarpBackgroundScan.maybeStart(context, settings.copy(warpBackgroundScan = true))
            },
        )
        Text(
            if (stored.isNotEmpty()) "Сохранено точек: ${stored.size} · первая ${stored.first()}" else "Сохранённых точек нет, используются стандартные.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        AppSecondaryButton(
            text = if (scanning) "Сканирование…" else "Сканировать сейчас",
            onClick = { scanNow() },
            enabled = !scanning,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
