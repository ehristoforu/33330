package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.MozillaAccount
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import java.util.Locale

@Composable
internal fun MozillaAccountHeader(
    activeAccount: MozillaAccount?,
    engineLine: String,
    accountCount: Int,
    serverText: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            if (activeAccount != null) UiText.get(R.string.ui_akkaunt, activeAccount.displayName) else UiText.get(R.string.ui_akkaunt_ne_dobavlen),
            style = MaterialTheme.typography.titleSmall,
            color = if (activeAccount != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Text(
            UiText.get(R.string.ui_akkauntov, engineLine, accountCount),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Text(
            serverText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
    }
}

@Composable
internal fun MozillaQuotaBlock(
    hasQuota: Boolean,
    unlimited: Boolean,
    percent: Float,
    usedBytes: Long,
    limitBytes: Long,
    resetAt: String,
    hasActiveAccount: Boolean,
) {
    if (hasQuota) {
        val fraction = if (unlimited) 0f else (percent / 100f).coerceIn(0f, 1f)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (unlimited) UiText.get(R.string.ui_kvota_bez_limita) else UiText.get(R.string.ui_kvota_iz_87580e, formatGiB(usedBytes), formatGiB(limitBytes)),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                if (!unlimited) {
                    Text(
                        String.format(Locale.ROOT, "%.0f%%", percent),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (percent >= 90f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
            if (!unlimited) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (percent >= 90f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
            if (resetAt.isNotBlank()) {
                Text(
                    UiText.get(R.string.ui_sbros_kvoty, resetAt.take(10)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else if (hasActiveAccount) {
        Text(
            UiText.get(R.string.ui_kvota_net_dannyh_nazhmite_obnovit_kvotu),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun MozillaActionsBlock(
    hasAccounts: Boolean,
    starting: Boolean,
    running: Boolean,
    serversRefreshing: Boolean,
    quotaRefreshing: Boolean,
    hasActiveAccount: Boolean,
    onPassword: () -> Unit,
    onBrowser: () -> Unit,
    onServers: () -> Unit,
    onAccounts: () -> Unit,
    onRefreshQuota: () -> Unit,
) {
    if (!hasAccounts) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_po_parolyu),
                onClick = onPassword,
                enabled = !starting,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "WebView",
                onClick = onBrowser,
                enabled = !starting,
                modifier = Modifier.weight(1f),
            )
        }
        AppSecondaryButton(
            text = UiText.get(R.string.ui_servery_guardian),
            onClick = onServers,
            enabled = !running && !serversRefreshing,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_akkaunty),
                onClick = onAccounts,
                enabled = !starting,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_servery),
                onClick = onServers,
                enabled = !running && !serversRefreshing,
                modifier = Modifier.weight(1f),
            )
        }
        AppSecondaryButton(
            text = if (quotaRefreshing) UiText.get(R.string.ui_obnovlenie_kvoty) else UiText.get(R.string.ui_obnovit_kvotu),
            onClick = onRefreshQuota,
            enabled = hasActiveAccount && !quotaRefreshing,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun MozillaProblemText(problem: String) {
    Text(
        problem,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
        maxLines = 3,
    )
}
