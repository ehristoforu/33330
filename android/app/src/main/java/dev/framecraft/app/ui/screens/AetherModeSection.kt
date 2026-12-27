package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import dev.framecraft.app.connect.AetherEngine
import dev.framecraft.app.connect.BaseExitPolicy
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun AetherModeSection(
    settings: AppSettings,
    expanded: Boolean,
    running: Boolean,
    onToggle: () -> Unit,
) {
    val ctx = LocalContext.current
    val ready = remember { AetherEngine.available(ctx) }
    val protocolKey = BaseModeCatalog.normalizeAetherProtocol(settings.aetherProtocol)
    val parts = buildList {
        add(BaseModeCatalog.aetherProtocolLabel(protocolKey))
        if (protocolKey == "gool" || protocolKey == "mim") {
            add("NAT64 " + BaseModeCatalog.aetherNat64Label(settings.aetherNat64))
        }
        add(BaseModeCatalog.aetherScanLabel(settings.aetherScan))
    }
    val location = BaseExitPolicy.spec(settings.baseExitCountries, settings.baseExitCountriesExclude).ifBlank { "Авто" }
    Text(
        "Aether: ${if (ready) "готов" else "модуль не установлен"} · ${parts.joinToString(" · ")} · выход: $location",
        style = MaterialTheme.typography.labelSmall,
        color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    AppSecondaryButton(
        text = if (expanded) "Скрыть настройки" else "Настройки",
        onClick = onToggle,
        enabled = !running,
        modifier = Modifier.fillMaxWidth(),
    )
}
