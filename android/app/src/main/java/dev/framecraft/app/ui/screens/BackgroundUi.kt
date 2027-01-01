package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
fun BackgroundAccessBanner(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (!TgProxyBackground.isRestricted(ctx)) return
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            UiText.get(R.string.ui_fon_kontroliruetsya_sistemoy_servis_mozhet_ostan),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_razreshit_fon),
                onClick = { TgProxyBackground.requestBackgroundAccess(ctx) },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_avtozapusk),
                onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun BackgroundAccessSection(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val exempt = TgProxyBackground.isBatteryExempt(ctx)
    val restricted = !exempt
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(UiText.get(R.string.ui_fonovaya_rabota), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = colors.primary)
        Text(
            if (restricted) UiText.get(R.string.ui_fon_pod_kontrolem_sistemy_razreshite_avtozapusk, TgProxyBackground.currentOem().label)
            else UiText.get(R.string.ui_limitov_batarei_net_dopolnitelno_mozhno_vklyuchi, TgProxyBackground.currentOem().label),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_razreshit_fon),
                onClick = { TgProxyBackground.requestBackgroundAccess(ctx) },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_avtozapusk_v_proshivke),
                onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                modifier = Modifier.weight(1f),
            )
        }
        if (!TgProxyBackground.isNotificationPermissionGranted(ctx)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_razreshit_uvedomleniya),
                    onClick = { TgProxyBackground.openNotificationSettings(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun BackgroundOnboardingDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val notifications = TgProxyBackground.isNotificationPermissionGranted(ctx)
    val exempt = TgProxyBackground.isBatteryExempt(ctx)
    val autostart = TgProxyBackground.isAutostartConfirmed(ctx)
    AlertDialog(
        onDismissRequest = {
            TgProxyBackground.markOnboardingCompleted(ctx)
            onDismiss()
        },
        title = { Text(UiText.get(R.string.ui_fonovaya_rabota_servisa), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    UiText.get(R.string.ui_chtoby_telegram_servis_i_soedinenie_rabotali_v_f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppSecondaryButton(
                    text = if (notifications) UiText.get(R.string.ui_uvedomleniya_razresheny) else UiText.get(R.string.ui_razreshit_uvedomleniya),
                    onClick = {
                        TgProxyBackground.openNotificationSettings(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = if (exempt) UiText.get(R.string.ui_batareya_bez_limitov) else UiText.get(R.string.ui_ubrat_limity_batarei),
                    onClick = {
                        TgProxyBackground.requestBackgroundAccess(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = if (autostart) UiText.get(R.string.ui_avtozapusk_otmechen) else UiText.get(R.string.ui_nastroit_avtozapusk),
                    onClick = {
                        TgProxyBackground.openAutostartSettings(ctx)
                        TgProxyBackground.markAutostartConfirmed(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                TgProxyBackground.markOnboardingCompleted(ctx)
                onDismiss()
            }) { Text(UiText.get(R.string.ui_pozzhe)) }
        },
    )
}
