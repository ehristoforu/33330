package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.framecraft.app.tunnel.LogCategory
import dev.framecraft.app.tunnel.LogEntry
import dev.framecraft.app.tunnel.LogSeverity
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

@Composable
internal fun LogRow(
    entry: LogEntry,
    timeFormat: SimpleDateFormat,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val color = when (entry.severity) {
        LogSeverity.OK -> FrameCraftColors.connected
        LogSeverity.ERROR -> colors.error
        LogSeverity.WARN -> FrameCraftColors.warning
        LogSeverity.INFO -> colors.onSurface
    }
    val catColor = logCategoryColor(entry.category, colors.primary)
    val timestamp = maxOf(entry.lastAtMs, entry.atMs)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FrameCraft Log", entry.message))
                Toast.makeText(context, "Строка скопирована", Toast.LENGTH_SHORT).show()
            }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = if (timestamp > 0) timeFormat.format(Date(timestamp)) else "--:--:--",
            color = colors.onSurfaceVariant,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.5.sp,
            modifier = Modifier.width(56.dp).padding(top = 2.dp),
        )
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(catColor),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = entry.message,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        if (entry.count > 1) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "×${entry.count}",
                color = colors.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

internal fun logCategoryColor(category: LogCategory, primary: Color): Color = when (category) {
    LogCategory.CONNECTION -> primary
    LogCategory.NETWORK -> Color(0xFF0EA5E9)
    LogCategory.CARRIER -> Color(0xFFF97316)
    LogCategory.DNS -> Color(0xFF06B6D4)
    LogCategory.TOR -> Color(0xFF8B5CF6)
    LogCategory.BASE -> Color(0xFFEAB308)
    LogCategory.TGPROXY -> Color(0xFF2DD4BF)
    LogCategory.SCAN -> Color(0xFF22C55E)
    LogCategory.SPEED -> Color(0xFFF59E0B)
    LogCategory.ROUTING -> Color(0xFF6366F1)
    LogCategory.PROBE -> FrameCraftColors.connected
    LogCategory.CORE -> Color(0xFF94A3B8)
    LogCategory.SYSTEM -> Color(0xFF94A3B8)
}

internal fun shareLogs(context: Context, text: String) {
    if (text.isBlank()) {
        Toast.makeText(context, "Логов пока нет", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val f = File(context.cacheDir, "framecraft-logs.txt")
        f.writeText(text, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Экспорт логов"))
    }.onFailure {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text.take(32000))
        }
        context.startActivity(Intent.createChooser(intent, "Поделиться логами"))
    }
}
