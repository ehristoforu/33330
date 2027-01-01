package dev.framecraft.app.ui.components
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.framecraft.app.ui.theme.AppMotion
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.util.Locale

@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    tone: Color = MaterialTheme.colorScheme.primary,
) {
    val animatedTone by animateColorAsState(
        targetValue = tone,
        animationSpec = tween(AppMotion.COMMON_MS, easing = AppMotion.standard),
        label = "pill_tone",
    )
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            fontFeatureSettings = "tnum",
        ),
        fontWeight = FontWeight.Medium,
        color = animatedTone,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
fun PingBadge(text: String, modifier: Modifier = Modifier) {
    val tone = when {
        text.startsWith(UiText.get(R.string.ui_oshibka)) -> MaterialTheme.colorScheme.error
        else -> FrameCraftColors.connected
    }
    Pill(text, modifier, tone)
}

@Composable
fun CountryBadge(code: String, modifier: Modifier = Modifier) {
    val c = code.trim().uppercase()
    if (c.isBlank()) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(
            c,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            ),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun countryName(code: String): String =
    runCatching { Locale("", code.trim().uppercase()).displayCountry }.getOrDefault(code)
