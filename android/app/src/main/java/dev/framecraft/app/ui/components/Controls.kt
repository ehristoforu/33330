package dev.framecraft.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.framecraft.app.ui.theme.AppMotion
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.AppSurfaces

data class SwitchOption(val value: String, val label: String)

@Composable
fun SegmentedModeSwitch(
    options: List<SwitchOption>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = AppShapes.lg,
        color = AppSurfaces.block(),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { opt ->
                val active = opt.value == selected
                val interaction = remember { MutableInteractionSource() }
                val bg by animateColorAsState(
                    targetValue = if (active) colors.primary else Color.Transparent,
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                    label = "seg_bg",
                )
                val fg by animateColorAsState(
                    targetValue = if (active) colors.onPrimary else colors.onSurface,
                    animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
                    label = "seg_fg",
                )
                Surface(
                    shape = AppShapes.md,
                    color = bg,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .pressScale(interaction, enabled, sparkleColor = fg)
                        .clip(AppShapes.md)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = enabled,
                        ) { onSelect(opt.value) },
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = opt.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (enabled) fg else fg.copy(alpha = 0.5f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ProtocolChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    isError: Boolean = false,
    dotColor: Color? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val neutralFill = AppSurfaces.block()
    val bg by animateColorAsState(
        targetValue = when {
            isError -> colors.errorContainer
            selected -> colors.primary
            else -> neutralFill
        },
        animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
        label = "chip_bg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            isError -> colors.onErrorContainer
            selected -> colors.onPrimary
            else -> colors.onSurface
        },
        animationSpec = tween(AppMotion.MID_MS, easing = AppMotion.standard),
        label = "chip_fg",
    )
    Surface(
        shape = AppShapes.full,
        color = bg,
        modifier = modifier
            .heightIn(min = 44.dp)
            .pressScale(interaction, enabled, pressedScale = 0.96f, sparkleColor = fg)
            .clip(AppShapes.full)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (enabled) fg else fg.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

@Composable
fun QrCodeDialog(
    title: String,
    payload: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val bitmap = remember(payload) { generateQrBitmap(payload, 512) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Medium) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (bitmap != null) {
                    Surface(
                        shape = AppShapes.md,
                        color = Color.White,
                        modifier = Modifier.padding(4.dp),
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "QR",
                            modifier = Modifier
                                .size(220.dp)
                                .padding(12.dp),
                        )
                    }
                }
                Text(
                    text = payload,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onCopy) { Text("Копировать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

private fun generateQrBitmap(content: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        val offset = y * size
        for (x in 0 until size) {
            pixels[offset + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, size, 0, 0, size, size)
    }
}.getOrNull()
