package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.FrameCraftMark

@Composable
internal fun GeneralSettingsCategory(
    vm: AppViewModel,
    s: AppSettings,
    effectiveTheme: String,
    onRequestReset: () -> Unit,
) {
    val ctx = LocalContext.current
    SettingsCard(UiText.get(R.string.ui_oformlenie)) {
        SettingChoiceRow(
            title = UiText.get(R.string.ui_tema),
            options = listOf("light" to UiText.get(R.string.ui_svetlaya), "dark" to UiText.get(R.string.ui_temnaya)),
            selected = effectiveTheme,
            onSelect = { vm.setTheme(it) },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_vibrootklik),
            subtitle = UiText.get(R.string.ui_otklik_na_nazhatiya_i_pereklyuchateli),
            checked = s.hapticsEnabled,
            onCheckedChange = { vm.setHaptics(it) },
        )
    }
    SettingsCard(UiText.get(R.string.ui_rezervnaya_kopiya)) {
        Text(
            UiText.get(R.string.ui_nastroyki_profili_i_mosty_cherez_bufer_obmena),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_eksport),
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val raw = vm.exportSettingsBackup()
                    cm?.setPrimaryClip(ClipData.newPlainText("framecraft_backup", raw))
                    vm.notify(UiText.get(R.string.ui_rezervnaya_kopiya_skopirovana))
                },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_import),
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    vm.notify(vm.importSettingsBackup(raw))
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
    SettingsCard(UiText.get(R.string.ui_sbros_1b421d)) {
        Text(
            UiText.get(R.string.ui_profili_servery_i_akkaunty_sohranyatsya),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AppSecondaryButton(
            text = UiText.get(R.string.ui_sbrosit_nastroyki),
            onClick = onRequestReset,
            toneError = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun NetworkSettingsCategory(vm: AppViewModel, s: AppSettings) {
    val ctx = LocalContext.current
    SettingsCard(UiText.get(R.string.ui_soedinenie)) {
        SettingSwitchRow(
            title = UiText.get(R.string.ui_otklyuchat_ipv6),
            subtitle = UiText.get(R.string.ui_ne_ispolzovat_ipv6_v_soedinenii),
            checked = s.blockIPv6,
            onCheckedChange = { v -> vm.updateSettings { it.copy(blockIPv6 = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_zaschita_pri_obryve),
            subtitle = UiText.get(R.string.ui_otklyuchat_set_pri_obryve_soedineniya),
            checked = s.killSwitch,
            onCheckedChange = { v ->
                vm.updateSettings { it.copy(killSwitch = v) }
                if (!v) {
                    runCatching {
                        ctx.startService(
                            android.content.Intent(ctx, dev.framecraft.app.tunnel.FrameCraftVpnService::class.java)
                                .setAction(dev.framecraft.app.tunnel.FrameCraftVpnService.ACTION_UNBLOCK),
                        )
                    }
                }
            },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_derzhat_soedinenie),
            subtitle = UiText.get(R.string.ui_perepodklyuchatsya_pri_sboe_i_smene_seti),
            checked = s.keepConnected,
            onCheckedChange = { v -> vm.updateSettings { it.copy(keepConnected = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_uderzhivat_v_fone),
            subtitle = UiText.get(R.string.ui_ne_snimat_zaschitu_vo_vremya_raboty),
            checked = s.wakeLockEnabled || s.wifiLockEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(wakeLockEnabled = v, wifiLockEnabled = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_avtozapusk_pri_zagruzke),
            subtitle = UiText.get(R.string.ui_podklyuchatsya_posle_perezagruzki),
            checked = s.autoConnect,
            onCheckedChange = { v -> vm.updateSettings { it.copy(autoConnect = v) } },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_proverka_seti_posle_podklyucheniya),
            subtitle = UiText.get(R.string.ui_ip_zaderzhka_i_skorost_srazu_posle_starta),
            checked = s.probeEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(probeEnabled = v, autoProbeAfterConnect = v) } },
        )
    }
    SettingsCard(UiText.get(R.string.ui_dns_soedinenie_6900bf)) {
        SettingChoiceRow(
            title = UiText.get(R.string.ui_skorost_dns),
            subtitle = UiText.get(R.string.ui_vliyaet_na_skorost_razresheniya_imen),
            options = listOf("balanced" to UiText.get(R.string.ui_obychnyy), "fast" to UiText.get(R.string.ui_bystryy), "turbo" to UiText.get(R.string.ui_maksimum)),
            selected = s.dnsSpeedMode,
            onSelect = { k -> vm.updateSettings { it.copy(dnsSpeedMode = k) } },
        )
    }
    SettingsCard(UiText.get(R.string.ui_zhurnal_i_zapusk)) {
        SettingChoiceRow(
            title = UiText.get(R.string.ui_uroven_logov),
            subtitle = UiText.get(R.string.ui_debug_pishet_podrobnyy_zhurnal),
            options = listOf("info" to "Info", "debug" to "Debug"),
            selected = s.logLevel,
            onSelect = { vm.setLogLevel(it) },
        )
        SettingDivider()
        SettingSwitchRow(
            title = UiText.get(R.string.ui_etapy_podklyucheniya),
            subtitle = UiText.get(R.string.ui_pokazyvat_shagi_zapuska),
            checked = s.connectionPipelineEnabled,
            onCheckedChange = { v -> vm.updateSettings { it.copy(connectionPipelineEnabled = v) } },
        )
    }
    SettingsCard(UiText.get(R.string.ui_taymery)) {
        SettingChoiceRow(
            title = UiText.get(R.string.ui_keepalive_sekund),
            options = listOf(
                "0" to UiText.get(R.string.ui_vykl_d04c64), "10" to "10", "30" to "30", "60" to "60",
            ),
            selected = s.keepAliveSeconds.toString(),
            onSelect = { v -> vm.updateSettings { it.copy(keepAliveSeconds = v.toIntOrNull() ?: 0) } },
        )
        SettingDivider()
        SettingChoiceRow(
            title = UiText.get(R.string.ui_maksimalnaya_pauza_perepodklyucheniya),
            subtitle = UiText.get(R.string.ui_sekund),
            options = listOf(15, 30, 60, 120).map { it.toString() to it.toString() },
            selected = s.reconnectMaxBackoffSeconds.toString(),
            onSelect = { v -> vm.updateSettings { it.copy(reconnectMaxBackoffSeconds = v.toIntOrNull() ?: 30) } },
        )
    }
}

@Composable
internal fun TgSettingsCategory() {
    SettingsCard {
        BackgroundAccessSection()
        Text(
            UiText.get(R.string.ui_servis_vosstanavlivaetsya_posle_sna_i_smeny_seti),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun AccountsSettingsCategory(
    vm: AppViewModel,
    vkOk: Boolean,
    maxOk: Boolean,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    SettingsCard(UiText.get(R.string.ui_akkaunty)) {
        Text(
            UiText.get(R.string.ui_tokeny_hranyatsya_v_android_keystore),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AccountRow("VK", vkOk, onVkLogin) { vm.clearAuthToken("vk") }
        SettingDivider()
        AccountRow("MAX", maxOk, onMaxLogin) { vm.clearAuthToken("max") }
    }
}

@Composable
private fun AccountRow(label: String, connected: Boolean, onLogin: () -> Unit, onLogout: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                if (connected) UiText.get(R.string.ui_podklyuchen) else UiText.get(R.string.ui_ne_podklyuchen),
                style = MaterialTheme.typography.bodySmall,
                color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = if (connected) UiText.get(R.string.ui_obnovit) else UiText.get(R.string.ui_voyti),
                onClick = onLogin,
                modifier = Modifier.weight(1f),
            )
            if (connected) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_vyyti),
                    onClick = onLogout,
                    toneError = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun InfoSettingsCategory() {
    val ctx = LocalContext.current
    val repoUrl = "https://github.com/${BuildConfig.REPO}"
    var showLicenses by remember { mutableStateOf(false) }
    SettingsCard(UiText.get(R.string.ui_o_prilozhenii)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            FrameCraftMark(size = 32.dp)
            Column {
                Text(
                    "FrameCraft v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        SettingDivider()
        AppSecondaryButton(
            text = "GitHub · ${BuildConfig.REPO}",
            onClick = {
                runCatching {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            modifier = Modifier.fillMaxWidth().height(44.dp),
        )
    }
    SettingsCard(UiText.get(R.string.ui_dokumenty)) {
        AppSecondaryButton(
            text = UiText.get(R.string.ui_litsenzii_otkrytogo_po),
            onClick = { showLicenses = true },
            modifier = Modifier.fillMaxWidth().height(44.dp),
        )
    }
    if (showLicenses) LicensesDialog(onDismiss = { showLicenses = false })
}
