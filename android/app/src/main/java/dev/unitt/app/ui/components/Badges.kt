package dev.unitt.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.unitt.app.ui.theme.UnittColors
import java.util.Locale

/** Единая «пилюля» статуса вместо ручных бейджей на каждом экране. */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    tone: Color = MaterialTheme.colorScheme.primary,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = tone,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(tone.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun PingBadge(text: String, modifier: Modifier = Modifier) {
    val tone = when {
        text.startsWith("Ошибка") -> MaterialTheme.colorScheme.error
        else -> UnittColors.connected
    }
    Pill(text, modifier, tone)
}

@Composable
fun CountryBadge(code: String, modifier: Modifier = Modifier) {
    val c = code.trim().uppercase()
    if (c.isBlank()) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(countryFlag(c), style = MaterialTheme.typography.labelMedium)
        Text(
            " $c",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** ISO-3166 alpha-2 → флаг-эмодзи, без внешних зависимостей. */
fun countryFlag(code: String): String {
    val c = code.trim().uppercase()
    if (c.length != 2 || c.any { it !in 'A'..'Z' }) return ""
    val first = Character.toChars(0x1F1E6 + (c[0] - 'A'))
    val second = Character.toChars(0x1F1E6 + (c[1] - 'A'))
    return String(first) + String(second)
}

fun countryName(code: String): String =
    runCatching { Locale("", code.trim().uppercase()).displayCountry }.getOrDefault(code)
