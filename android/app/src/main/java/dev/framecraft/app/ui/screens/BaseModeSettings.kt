package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.PresetOption
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        AppSwitch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
internal fun ModeSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ModeAdvancedSettings(
    mode: String,
    settings: AppSettings,
    enabled: Boolean,
    onSave: ((AppSettings) -> AppSettings) -> Unit,
    awgProfile: ParsedVpnConfig? = null,
    onImportAwg: () -> Unit = {},
    onClearAwg: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mode == BaseModeCatalog.HYBRID) {
            HybridAdvancedSection(settings = settings, enabled = enabled, onSave = onSave)
        }
        if (mode != BaseModeCatalog.BASE && mode != BaseModeCatalog.AUTO && mode != BaseModeCatalog.AETHER) {
            EndpointAdvancedSection(mode = mode, settings = settings, enabled = enabled, onSave = onSave)
        }
        if (mode == BaseModeCatalog.AETHER) {
            AetherAdvancedSection(settings = settings, enabled = enabled, onSave = onSave)
        }
        if (mode == BaseModeCatalog.MASQUE) {
            MasqueAdvancedSection(settings = settings, enabled = enabled, onSave = onSave)
        }
        if (mode == BaseModeCatalog.BASE || mode == BaseModeCatalog.HYBRID) {
            EngineAdvancedSection(settings = settings, enabled = enabled, onSave = onSave)
        }
        if (mode == BaseModeCatalog.AUTOWARP || (mode == BaseModeCatalog.HYBRID && settings.hybridWarpSplit)) {
            AwgAdvancedSection(
                settings = settings,
                enabled = enabled,
                awgProfile = awgProfile,
                onImportAwg = onImportAwg,
                onClearAwg = onClearAwg,
                onSave = onSave,
            )
        }
        if (mode != BaseModeCatalog.AETHER) {
            DnsAdvancedSection(settings = settings, enabled = enabled, onSave = onSave)
        }
    }
}
