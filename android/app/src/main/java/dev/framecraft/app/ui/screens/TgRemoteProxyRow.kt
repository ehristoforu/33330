package dev.framecraft.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.data.TgRemoteProxy
import dev.framecraft.app.ui.Haptics
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
internal fun TgRemoteProxyRow(proxy: TgRemoteProxy, haptics: Haptics) {
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Surface(
        color = colors.surfaceVariant.copy(alpha = 0.35f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = AppShapes.lg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        TgRemoteParser.displayName(proxy),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${proxy.server}:${proxy.port} · ${TgRemoteParser.maskSecret(proxy.secret)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    proxy.alive -> Pill("${proxy.pingMs} мс", tone = pingTone(proxy.pingMs))
                    proxy.checked -> Pill("не отвечает", tone = colors.error)
                    else -> Pill("не проверен", tone = colors.onSurfaceVariant)
                }
            }
            if (proxy.checked && !proxy.alive && proxy.error.isNotBlank()) {
                Text(
                    proxy.error.take(60),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                AppPrimaryButton(
                    text = "В Telegram",
                    onClick = { openInTelegram(ctx, proxy, haptics) },
                    height = 36.dp,
                    icon = Icons.Filled.Send,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        copyToClipboard(ctx, "FrameCraft TG link", TgRemoteParser.buildLink(proxy))
                        haptics.confirm()
                        Toast.makeText(ctx, "Ссылка на узел скопирована", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun pingTone(ms: Long): Color = when {
    ms <= 200L -> FrameCraftColors.connected
    ms <= 500L -> FrameCraftColors.warning
    else -> MaterialTheme.colorScheme.error
}

private fun openInTelegram(ctx: Context, proxy: TgRemoteProxy, haptics: Haptics) {
    openTelegramLink(ctx, TgRemoteParser.buildLink(proxy), haptics)
}

internal fun openTelegramLink(ctx: Context, link: String, haptics: Haptics) {
    haptics.tick()
    val opened = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        copyToClipboard(ctx, "FrameCraft TG link", link)
        haptics.confirm()
        Toast.makeText(ctx, "Telegram не открылся — ссылка скопирована", Toast.LENGTH_SHORT).show()
    }
}

internal fun openUrlOrCopy(ctx: Context, url: String) {
    val opened = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        copyToClipboard(ctx, "FrameCraft TG source", url)
        Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
    }
}
