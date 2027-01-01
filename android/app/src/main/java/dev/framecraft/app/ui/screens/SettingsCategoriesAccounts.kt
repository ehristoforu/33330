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
