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
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgSettingsEngineSection(
    s: AppSettings,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
    onRotateSecret: () -> Unit,
) {
    var socksUser by remember(s.tgProxySocksUser) { mutableStateOf(s.tgProxySocksUser) }
    var socksPass by remember(s.tgProxySocksPass) { mutableStateOf(s.tgProxySocksPass) }

    TgGroupLabel(UiText.get(R.string.ui_tls_i_transport))
    TgSwitchRow("Split ClientHello", UiText.get(R.string.ui_razdelenie_startovogo_paketa_tls), s.tgProxySplit) { v ->
        onApply { it.copy(tgProxySplit = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_musor_v_zapisyah), UiText.get(R.string.ui_sluchaynoe_zapolnenie_zapisey_tls), s.tgProxyPadding) { v ->
        onApply { it.copy(tgProxyPadding = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_split_vseh_domenov), UiText.get(R.string.ui_razdelenie_dlya_lyubyh_domenov_ne_tolko_telegram), s.tgProxySplitAll) { v ->
        onApply { it.copy(tgProxySplitAll = v) }
    }
    TgSwitchRow("Flowseal per-DC", UiText.get(R.string.ui_rezervnye_anycast_domeny_po_dc), s.tgProxyFlowseal) { v ->
        onApply { it.copy(tgProxyFlowseal = v) }
    }
    TgSwitchRow("TCP NoDelay", UiText.get(R.string.ui_otklyuchit_algoritm_nagla), s.tgProxyTcpNoDelay) { v ->
        onApply { it.copy(tgProxyTcpNoDelay = v) }
    }
    Text(UiText.get(R.string.ui_rezhim_razdeleniya_tls), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to UiText.get(R.string.ui_avto), "multisplit" to "MultiSplit", "sni_mid" to "SNI Mid").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxySplitMode == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxySplitMode = id) }
            }
        }
    }
    TgNumberField(UiText.get(R.string.ui_zaderzhka_split_ms_0_50), s.tgProxySplitDelayMs, 0..50, allowZero = true) { v ->
        onApply { it.copy(tgProxySplitDelayMs = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_razbienie_zapisey), UiText.get(R.string.ui_razbivat_tls_zapisi_pri_razdelenii), s.tgProxyRecordFragment) { v ->
        onApply { it.copy(tgProxyRecordFragment = v) }
    }
    Text(UiText.get(R.string.ui_profil_tls_otpechatka), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    listOf("auto", "chrome", "chrome155", "firefox", "safari", "ios", "android", "randomized").chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { fp ->
                ProtocolChip(fp, s.tgProxyFingerprint == fp, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyFingerprint = fp) }
                }
            }
        }
    }
    TgNumberField(UiText.get(R.string.ui_mss_bayt_0_avto), s.tgProxyTcpMss, 500..1460, allowZero = true) { v ->
        onApply { it.copy(tgProxyTcpMss = v) }
    }
    TgNumberField(UiText.get(R.string.ui_pul_soedineniy_1_16), s.tgProxyPoolSize, 1..16) { v ->
        onApply { it.copy(tgProxyPoolSize = v) }
    }
    TgNumberField(UiText.get(R.string.ui_rezerv_na_slot_1_4), s.tgProxyStandby, 1..4) { v ->
        onApply { it.copy(tgProxyStandby = v) }
    }
    TgNumberField(UiText.get(R.string.ui_bufer_soketa_kb_32_2048), s.tgProxyBufferKb, 32..2048) { v ->
        onApply { it.copy(tgProxyBufferKb = v) }
    }
    TgNumberField(UiText.get(R.string.ui_vozrast_pula_s_0_avto), s.tgProxyZombieAgeSec, 15..600, allowZero = true) { v ->
        onApply { it.copy(tgProxyZombieAgeSec = v) }
    }
    TgNumberField(UiText.get(R.string.ui_keep_alive_ws_s_0_avto), s.tgProxyKeepAliveSec, 15..120, allowZero = true) { v ->
        onApply { it.copy(tgProxyKeepAliveSec = v) }
    }
    TgNumberField(UiText.get(R.string.ui_zaderzhka_happy_eyeballs_ms_100_1000), s.tgProxyHappyEyeballsMs, 100..1000) { v ->
        onApply { it.copy(tgProxyHappyEyeballsMs = v) }
    }
    Text(UiText.get(R.string.ui_semeystvo_adresov), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to UiText.get(R.string.ui_avto), "ipv4_only" to "IPv4", "ipv6_first" to "IPv6-first").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyIpFamily == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyIpFamily = id) }
            }
        }
    }

    TgGroupLabel(UiText.get(R.string.ui_media_i_energiya))
    TgSwitchRow(UiText.get(R.string.ui_sovmestimost_media), UiText.get(R.string.ui_plavnyy_handshake_dlya_zvonkov_i_media), s.tgProxySafeMedia) { v ->
        onApply { it.copy(tgProxySafeMedia = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_cdn_polosa), UiText.get(R.string.ui_raznosit_media_po_cdn_marshrutam), s.tgProxyCdnStripe) { v ->
        onApply { it.copy(tgProxyCdnStripe = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_energosberezhenie), UiText.get(R.string.ui_trottling_dozvonov_pri_slaboy_seti), s.tgProxyPowerSave) { v ->
        onApply { it.copy(tgProxyPowerSave = v) }
    }
    Text(UiText.get(R.string.ui_media_shlyuz), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(0 to UiText.get(R.string.ui_avto), 1 to "Flowseal 220", 2 to "Passthrough").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyMediaGateway == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyMediaGateway = id) }
            }
        }
    }
    Text(UiText.get(R.string.ui_fonovaya_qos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("auto" to UiText.get(R.string.ui_avto), "off" to UiText.get(R.string.ui_vykl_d04c64), "moderate" to UiText.get(R.string.ui_srednyaya), "severe" to UiText.get(R.string.ui_silnaya)).forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyBatteryQos == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyBatteryQos = id) }
            }
        }
    }
    TgSwitchRow(UiText.get(R.string.ui_optimistichnyy_socks5), UiText.get(R.string.ui_bystryy_otvet_do_ustanovleniya_soedineniya), s.tgProxySocksOptimistic) { v ->
        onApply { it.copy(tgProxySocksOptimistic = v) }
    }
    Text(UiText.get(R.string.ui_kanal_socks5), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(-1 to UiText.get(R.string.ui_avto), 1 to "Anycast", 0 to "Worker").forEach { (id, label) ->
            ProtocolChip(label, s.tgProxyUplinkMode == id, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgProxyUplinkMode = id) }
            }
        }
    }
    OutlinedTextField(
        value = socksUser,
        onValueChange = { v ->
            val clean = v.trim().take(128)
            socksUser = clean
            onApply { it.copy(tgProxySocksUser = clean) }
        },
        label = { Text(UiText.get(R.string.ui_login_socks5)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = socksPass,
        onValueChange = { v ->
            val clean = v.trim().take(128)
            socksPass = clean
            onApply { it.copy(tgProxySocksPass = clean) }
        },
        label = { Text(UiText.get(R.string.ui_parol_socks5)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )

    TgGroupLabel(UiText.get(R.string.ui_servis))
    TgSwitchRow(UiText.get(R.string.ui_zapusk_vmeste_s_soedineniem), UiText.get(R.string.ui_zapuskat_i_ostanavlivat_servis_vmeste_s_podklyuc), s.tgProxySyncVpn) { v ->
        onApply { it.copy(tgProxySyncVpn = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_avtozapusk), UiText.get(R.string.ui_zapuskat_pri_otkrytii_prilozheniya_i_posle_perez), s.tgProxyAutoStart) { v ->
        onApply { it.copy(tgProxyAutoStart = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_ostanovka_po_prostoyu), UiText.get(R.string.ui_ostanovka_cherez_15_minut_bez_soedineniy_pri_vyk), s.tgProxyAutoStop) { v ->
        onApply { it.copy(tgProxyAutoStop = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_podrobnye_logi), UiText.get(R.string.ui_zapisyvat_diagnostiku_dvizhka_v_zhurnal), s.tgProxyVerbose) { v ->
        onApply { it.copy(tgProxyVerbose = v) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ProtocolChip(UiText.get(R.string.ui_novyy_sekret), false, modifier = Modifier.weight(1f)) {
            onTick()
            onRotateSecret()
        }
    }
}
