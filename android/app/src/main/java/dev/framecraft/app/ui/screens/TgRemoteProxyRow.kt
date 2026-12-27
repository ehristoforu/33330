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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        "${proxy.server}:${proxy.port}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "secret ${TgRemoteParser.maskSecret(proxy.secret)}" +
                            if (proxy.checked && proxy.alive) " · MTProto" else
                                if (proxy.checked && !proxy.alive && proxy.error.isNotBlank()) " · ${proxy.error.take(40)}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (proxy.checked && !proxy.alive) colors.error else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    proxy.alive -> Pill("${proxy.pingMs} мс", tone = pingTone(proxy.pingMs))
                    proxy.checked -> Pill("не отвечает", tone = colors.error)
                    else -> Pill("не проверен", tone = colors.onSurfaceVariant)
                }
                IconButton(
                    onClick = {
                        copyToClipboard(ctx, "FrameCraft TG proxy", TgRemoteParser.buildLink(proxy))
                        haptics.confirm()
                        Toast.makeText(ctx, "Ссылка на прокси скопирована", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", modifier = Modifier.size(16.dp))
                }
            }
            AppPrimaryButton(
                text = "В Telegram",
                onClick = { openInTelegram(ctx, proxy, haptics) },
                height = 34.dp,
                icon = Icons.Filled.Send,
                modifier = Modifier.fillMaxWidth(),
            )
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
    val link = TgRemoteParser.buildLink(proxy)
    haptics.tick()
    val opened = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        copyToClipboard(ctx, "FrameCraft TG proxy", link)
        haptics.confirm()
        Toast.makeText(ctx, "Telegram недоступен — ссылка скопирована", Toast.LENGTH_SHORT).show()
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
