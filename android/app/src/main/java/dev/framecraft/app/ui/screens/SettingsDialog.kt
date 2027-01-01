package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.RoundIconButton
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.theme.AppShapes

@Composable
fun SettingsDialog(
    vm: AppViewModel,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val s = cfg.settings
    val colors = MaterialTheme.colorScheme
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode(cfg.settings.netMode) }
        ?: cfg.profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }
    val vkOk = s.vkAccountToken.isNotBlank() || active?.vkAccessToken?.isNotBlank() == true
    val maxOk = s.maxAccountToken.isNotBlank() || active?.maxToken?.isNotBlank() == true
    val categories = listOf(UiText.get(R.string.ui_obschie), UiText.get(R.string.ui_set), "TG", UiText.get(R.string.ui_akkaunty), UiText.get(R.string.ui_obnovleniya), UiText.get(R.string.ui_info))
    val effectiveTheme = if (s.theme == "system") {
        if (isSystemInDarkTheme()) "dark" else "light"
    } else {
        s.theme
    }
    var category by remember { mutableStateOf(0) }
    var confirmReset by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BlurBehindWindow()
        Surface(
            modifier = Modifier
                .dialogEnter()
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            shape = AppShapes.alert,
            color = glassPanelColor(colors.surfaceContainerHigh),
            contentColor = colors.onSurface,
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        UiText.get(R.string.ui_nastroyki),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    RoundIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = UiText.get(R.string.ui_zakryt),
                        onClick = onDismiss,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.chunked(3).forEachIndexed { rowIndex, row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEachIndexed { colIndex, label ->
                                val index = rowIndex * 3 + colIndex
                                ProtocolChip(
                                    label = label,
                                    selected = category == index,
                                    onClick = { category = index },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (category) {
                        0 -> GeneralSettingsCategory(
                            vm = vm,
                            s = s,
                            effectiveTheme = effectiveTheme,
                            onRequestReset = { confirmReset = true },
                        )
                        1 -> NetworkSettingsCategory(vm = vm, s = s)
                        2 -> TgSettingsCategory()
                        3 -> AccountsSettingsCategory(
                            vm = vm,
                            vkOk = vkOk,
                            maxOk = maxOk,
                            onVkLogin = { onDismiss(); onVkLogin() },
                            onMaxLogin = { onDismiss(); onMaxLogin() },
                        )
                        4 -> UpdatesSettingsCategory()
                        else -> InfoSettingsCategory()
                    }
                }
                Spacer(Modifier.height(12.dp))
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_gotovo),
                    onClick = onDismiss,
                    height = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    if (confirmReset) {
        ResetSettingsDialog(
            onCancel = { confirmReset = false },
            onConfirm = {
                confirmReset = false
                vm.resetSettingsToDefaults()
                onDismiss()
            },
        )
    }
}
