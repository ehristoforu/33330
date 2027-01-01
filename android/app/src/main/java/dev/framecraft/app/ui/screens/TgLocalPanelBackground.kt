package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
internal fun TgLocalBackgroundSection() {
    val ctx = LocalContext.current
    if (TgProxyBackground.isRestricted(ctx)) {
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackgroundAccessBanner()
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_nastroyki_fona),
                onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}
