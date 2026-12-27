@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.framecraft.app.ui.screens

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.bridgeLabel
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
internal fun SectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun GroupHeader(
    name: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
        label = "group_arrow",
    )
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        shape = AppShapes.lg,
        modifier = Modifier.tactileClick(onClick = onToggle),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "Свернуть" else "Развернуть",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).rotate(arrowRotation),
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("$count мост(ов)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            onRename?.let {
                IconButton(onClick = it, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Переименовать", modifier = Modifier.size(17.dp))
                }
            }
            onDelete?.let {
                IconButton(onClick = it, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = "Удалить группу", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
internal fun BridgeRow(
    profile: Profile,
    isActive: Boolean,
    pingText: String?,
    isPinging: Boolean = false,
    onSelect: () -> Unit,
    onPing: (() -> Unit)? = null,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tactileClick(onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isActive) {
            Icon(Icons.Filled.CheckCircle, contentDescription = "Активен", tint = colors.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Pill(
            text = dev.framecraft.app.tor.TorBridges.kindOf(profile.torBridges) ?: "мост",
            tone = colors.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = bridgeLabel(profile.torBridges).ifBlank { profile.name },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isPinging) {
            Pill("проверка…", tone = colors.primary)
        } else if (pingText != null) {
            Pill(pingText, tone = if (pingText.startsWith("Ошибка")) colors.error else FrameCraftColors.connected)
        }
        onPing?.let {
            IconButton(onClick = it, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.NetworkCheck, contentDescription = "Пинг", modifier = Modifier.size(16.dp))
            }
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Edit, contentDescription = "Изменить", modifier = Modifier.size(16.dp))
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = colors.error, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun ProfileCard(
    profile: Profile,
    isActive: Boolean,
    pingText: String?,
    isPinging: Boolean,
    onSelect: () -> Unit,
    onPing: (() -> Unit)?,
    onEdit: () -> Unit,
    onExport: () -> Unit,
    onDuplicate: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isBridge = profile.torBridgeGroup.isNotBlank()
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        border = if (isActive) BorderStroke(1.5.dp, colors.primary) else null,
        shape = AppShapes.md,
        modifier = Modifier.tactileClick(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isActive) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Активен", tint = colors.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isBridge) profile.name.substringAfterLast(" · ").ifBlank { bridgeLabel(profile.torBridges) }
                    else profile.name.ifBlank { profile.server.host.ifBlank { "Без имени" } },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        isBridge -> profile.torBridgeGroup
                        profile.server.host.isBlank() -> "сервер не задан"
                        else -> "${profile.server.host}:${profile.server.port}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pingText != null || isPinging) {
                if (isPinging) Pill("проверка…", tone = colors.primary)
                else Pill(pingText.orEmpty(), tone = if (pingText?.startsWith("Ошибка") == true) colors.error else FrameCraftColors.connected)
            }
        }

        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isBridge) {
                Pill("мост", tone = colors.primary)
                Pill(
                    profile.torBridges.trim().substringBefore(' '),
                    tone = colors.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
            } else if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                Pill(nativeProtocolTitle(profile.protocol), tone = colors.primary)
                val summary = nativeProfileSummary(profile)
                summary.firstOrNull { it.first == "Транспорт" || it.first == "Тип" }?.let {
                    Pill(it.second, tone = colors.onSurfaceVariant)
                }
            } else {
                Pill(
                    if (profile.protocol == "fctt") providerLabel(profile.provider)
                    else if (profile.provider.isBlank()) profile.protocol
                    else "${profile.protocol} · ${profile.provider}",
                    tone = colors.primary,
                )
                Pill(carrierLabel(profile.carrier), tone = colors.onSurfaceVariant)
                if (profile.carrier == "turn" || profile.carrier == "direct") {
                    Pill("${profile.transport.lowercase()} · ${profile.obfs}", tone = colors.onSurfaceVariant)
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            onPing?.let {
                IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.NetworkCheck, contentDescription = "Пинг", modifier = Modifier.size(20.dp))
                }
            }
            if (!isBridge) {
                IconButton(onClick = onExport, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Share, contentDescription = "Экспорт / QR", modifier = Modifier.size(20.dp))
                }
                onDuplicate?.let {
                    IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Дублировать", modifier = Modifier.size(19.dp))
                    }
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = "Изменить", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = colors.error, modifier = Modifier.size(20.dp))
            }
        }
    }
}
