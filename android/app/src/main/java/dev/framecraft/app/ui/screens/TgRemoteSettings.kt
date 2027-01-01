package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgRemoteSettingsAccordion(
    s: AppSettings,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
) {
    var extrasText by remember(s.tgRemoteExtraSources) { mutableStateOf(s.tgRemoteExtraSources) }
    TgAccordionHeader(
        title = UiText.get(R.string.ui_nastroyki_udalennogo_rezhima),
        summary = UiText.get(R.string.ui_taymaut_s_potokov, s.tgRemoteTimeoutSec, s.tgRemoteConcurrency) +
            if (s.tgRemoteAutoRefresh) UiText.get(R.string.ui_kazhdye_min, s.tgRemoteIntervalMin) else UiText.get(R.string.ui_avtoobnovlenie_vykl),
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel(UiText.get(R.string.ui_dopolnitelnye_istochniki))
    Text(
        UiText.get(R.string.ui_ssylki_na_soobscheniya_ili_fayly_so_spiskami_mtp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = extrasText,
        onValueChange = { value ->
            extrasText = value
            onApply { it.copy(tgRemoteExtraSources = value) }
        },
        placeholder = { Text("https://t.me/…") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        maxLines = 6,
    )
    if (extrasText.isNotEmpty()) {
        Text(
            UiText.get(R.string.ui_dobavleno_adresov, TgRemoteParser.customSourceUrls(extrasText).size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    TgGroupLabel(UiText.get(R.string.ui_avtoobnovlenie))
    TgSwitchRow(
        title = UiText.get(R.string.ui_avtoobnovlenie),
        subtitle = UiText.get(R.string.ui_perechityvat_soobschenie_i_proveryat_uzly),
        checked = s.tgRemoteAutoRefresh,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoRefresh = value) }
    }
    Text(UiText.get(R.string.ui_interval_obnovleniya), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(15, 30, 60, 180).forEach { minutes ->
            ProtocolChip(UiText.get(R.string.ui_min, minutes), s.tgRemoteIntervalMin == minutes, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteIntervalMin = minutes) }
            }
        }
    }
    TgSwitchRow(
        title = UiText.get(R.string.ui_proveryat_posle_obnovleniya),
        subtitle = UiText.get(R.string.ui_proveryat_naydennye_uzly_srazu),
        checked = s.tgRemoteAutoCheck,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoCheck = value) }
    }

    TgGroupLabel(UiText.get(R.string.ui_proverka_mtproto))
    Text(UiText.get(R.string.ui_taymaut_proverki), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(3, 5, 8, 12).forEach { sec ->
            ProtocolChip(UiText.get(R.string.ui_s, sec), s.tgRemoteTimeoutSec == sec, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteTimeoutSec = sec) }
            }
        }
    }
    Text(UiText.get(R.string.ui_odnovremennyh_proverok), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(8, 16, 32, 50).forEach { n ->
            ProtocolChip("$n", s.tgRemoteConcurrency == n, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteConcurrency = n) }
            }
        }
    }
    TgSwitchRow(
        title = UiText.get(R.string.ui_ubirat_nerabochie),
        subtitle = UiText.get(R.string.ui_pokazyvat_zhivye_i_neproverennye_uzly),
        checked = s.tgRemoteHideDead,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteHideDead = value) }
    }
}
