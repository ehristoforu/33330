package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    Text(
        text = formatUptime(nowMs - connectedSinceMs),
        style = MaterialTheme.typography.labelMedium.copy(
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            fontFeatureSettings = "tnum",
        ),
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

fun providerLabel(p: String): String = when (p) {
    "vk" -> UiText.get(R.string.ui_vk_akkaunt)
    "vk-anon" -> UiText.get(R.string.ui_vk_heshi_legacy)
    "vk-teams" -> UiText.get(R.string.ui_vk_teams_gost)
    "ok" -> UiText.get(R.string.ui_ok_gost)
    "max" -> UiText.get(R.string.ui_max_akkaunt)
    "jitsi" -> UiText.get(R.string.ui_jitsi_komnata)
    "manual" -> UiText.get(R.string.ui_svoy_turn)
    else -> p
}

fun carrierLabel(c: String): String = when (c) {
    "tor" -> UiText.get(R.string.ui_tor_mosty)
    "turn" -> "TURN"
    "direct" -> "Direct UDP/TCP"
    "webrtc" -> "WebRTC DataChannel"
    "s3" -> "S3 Storage"
    "room-yadocs" -> UiText.get(R.string.ui_yandeks_dokumenty)
    "room-volga" -> UiText.get(R.string.ui_yandeks_volga)
    "room-boards" -> UiText.get(R.string.ui_yandeks_doski)
    "room-mailru" -> UiText.get(R.string.ui_mail_ru_dokumenty)
    "room-cups" -> "Cups.online"
    "room-avito" -> "Avito"
    "telemost" -> UiText.get(R.string.ui_yandeks_telemost)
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
    if (bytes < 1024L) return UiText.get(R.string.ui_b, bytes)
    val kb = bytes / 1024.0
    if (kb < 1024.0) return UiText.get(R.string.ui_1f_kb).format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return UiText.get(R.string.ui_1f_mb).format(mb)
    return UiText.get(R.string.ui_2f_gb).format(mb / 1024.0)
}

fun expiryLabel(expiresAt: Long): String {
    if (expiresAt <= 0) return UiText.get(R.string.ui_srok_bessrochno)
    val expired = expiresAt * 1000L < System.currentTimeMillis()
    val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
    return (if (expired) UiText.get(R.string.ui_istek) else UiText.get(R.string.ui_do)) + fmt.format(Date(expiresAt * 1000L))
}
