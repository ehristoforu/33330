package dev.unitt.app.ui.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.unitt.app.ui.theme.UnittColors
import kotlinx.coroutines.delay

/** Изолированный тикающий бейдж аптайма: тикает только сам, весь экран не трогает. */
@Composable
fun UptimeBadge(connectedSinceMs: Long, modifier: Modifier = Modifier) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connectedSinceMs) {
        if (connectedSinceMs <= 0L) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = UnittColors.connected.copy(alpha = 0.18f),
        modifier = modifier,
    ) {
        Text(
            text = formatUptime(nowMs - connectedSinceMs),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = UnittColors.connected,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

fun providerLabel(p: String): String = when (p) {
    "vk" -> "VK (аккаунт)"
    "vk-anon" -> "VK (хэши, legacy)"
    "vk-teams" -> "VK Teams (гость)"
    "ok" -> "OK (гость)"
    "max" -> "MAX (аккаунт)"
    "jitsi" -> "Jitsi (комната)"
    "manual" -> "Свой TURN"
    else -> p
}

fun carrierLabel(c: String): String = when (c) {
    "tor" -> "Tor (мосты)"
    "turn" -> "TURN"
    "direct" -> "Direct UDP/TCP"
    "webrtc" -> "WebRTC DataChannel"
    "s3" -> "S3 Storage"
    "room-yadocs" -> "Яндекс Документы"
    "room-volga" -> "Яндекс Волга"
    "room-boards" -> "Яндекс Доски"
    "room-mailru" -> "Mail.ru Документы"
    "room-cups" -> "Cups.online"
    "room-avito" -> "Avito"
    "telemost" -> "Яндекс Телемост"
    "oneme" -> "MAX WebRTC (oneme)"
    else -> c
}

fun modeForProvider(provider: String): String = when (provider) {
    "vk-anon" -> "hashes"
    "ok" -> "guest"
    "vk-teams" -> "guest"
    "jitsi" -> "room"
    else -> "account"
}

fun formatUptime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f КБ".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f МБ".format(mb)
    return "%.2f ГБ".format(mb / 1024.0)
}
