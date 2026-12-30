package dev.framecraft.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.MozillaAccount
import dev.framecraft.app.connect.MozillaUsage
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.Locale

@Composable
internal fun MozillaAccountsDialog(
    accounts: List<MozillaAccount>,
    activeId: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
    onActivate: (String) -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
    onOrder: (List<String>) -> Unit,
    onRefreshQuota: (String) -> Unit,
) {
    var removeTarget by remember { mutableStateOf<MozillaAccount?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Аккаунты Guardian", fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (accounts.isEmpty()) {
                    Text(
                        "Аккаунтов пока нет. Добавьте аккаунт Guardian, чтобы получать ProxyPass и следить за квотой.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(accounts, key = { _, acc -> acc.id }) { index, account ->
                            AccountRow(
                                account = account,
                                active = account.id == activeId || account.active,
                                enabled = enabled,
                                canMoveUp = index > 0,
                                canMoveDown = index < accounts.lastIndex,
                                onActivate = { onActivate(account.id) },
                                onToggle = { onEnabledChange(account.id, !account.enabled) },
                                onMoveUp = { onOrder(moveAccount(accounts, index, -1)) },
                                onMoveDown = { onOrder(moveAccount(accounts, index, 1)) },
                                onRefreshQuota = { onRefreshQuota(account.id) },
                                onRemove = { removeTarget = account },
                            )
                            if (index < accounts.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
                AppPrimaryButton(
                    text = "Добавить аккаунт",
                    onClick = onAdd,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Удалить аккаунт?", fontWeight = FontWeight.Medium) },
            text = {
                Text(
                    "Аккаунт ${target.displayName} и его токены будут удалены с устройства.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    onRemove(target.id)
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun AccountRow(
    account: MozillaAccount,
    active: Boolean,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onActivate: () -> Unit,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRefreshQuota: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    account.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (account.email.isNotBlank() && account.email != account.displayName) {
                    Text(
                        account.email,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                val status = statusLabel(account)
                Text(
                    if (account.retryAt.isNotBlank()) "$status · до ${account.retryAt.take(10)}" else status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (account.status == "ready") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                Text(
                    quotaLabel(account.usage),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProtocolChip("Активен", active, enabled = enabled && !active) { onActivate() }
            ProtocolChip(if (account.enabled) "Вкл" else "Выкл", account.enabled, enabled = enabled) { onToggle() }
            ProtocolChip("↑", false, enabled = enabled && canMoveUp) { onMoveUp() }
            ProtocolChip("↓", false, enabled = enabled && canMoveDown) { onMoveDown() }
            ProtocolChip("Квота", false, enabled = enabled) { onRefreshQuota() }
            ProtocolChip("Удалить", false, enabled = enabled, isError = true) { onRemove() }
        }
    }
}

private fun moveAccount(accounts: List<MozillaAccount>, index: Int, delta: Int): List<String> {
    val ids = accounts.map { it.id }.toMutableList()
    val target = index + delta
    if (index !in ids.indices || target !in ids.indices) return ids
    val moved = ids.removeAt(index)
    ids.add(target, moved)
    return ids
}

private fun statusLabel(account: MozillaAccount): String = when (account.status) {
    "ready" -> "Готов"
    "reserved" -> "Резерв по квоте"
    "reauth_required" -> "Нужен повторный вход"
    "unavailable" -> "Недоступен"
    "" -> "Неизвестно"
    else -> account.status
}

private fun quotaLabel(usage: MozillaUsage?): String {
    if (usage == null) return "Квота: нет данных"
    if (usage.unlimited) return "Квота: без лимита"
    val used = String.format(Locale.ROOT, "%.2f ГБ", usage.usedBytes / GIB)
    val limit = String.format(Locale.ROOT, "%.2f ГБ", usage.limitBytes / GIB)
    val percent = String.format(Locale.ROOT, "%.0f%%", usage.usedPercent)
    val reset = usage.resetAt.takeIf { it.isNotBlank() }?.let { " · сброс ${it.take(10)}" }.orEmpty()
    return "Квота: $used из $limit ($percent)$reset"
}

internal const val GIB = 1073741824.0
