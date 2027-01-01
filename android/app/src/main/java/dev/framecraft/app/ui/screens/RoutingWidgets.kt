package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.ui.components.tactileClick

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.data.SplitTunnel
import org.json.JSONArray
import org.json.JSONObject

data class AppListItem(
    val label: String,
    val packageName: String,
    val isSystem: Boolean,
    val icon: ImageBitmap?,
)

object AppIconCache {
    var cached: List<AppListItem>? = null
}

@Composable
fun ColumnScope.AppsPane(
    apps: List<AppListItem>,
    loading: Boolean,
    selected: List<String>,
    search: String,
    onSearch: (String) -> Unit,
    showSystem: Boolean,
    onToggleSystem: () -> Unit,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
) {
    val selectedSet = remember(selected) { selected.toSet() }
    if (loading) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val filtered = remember(apps, search, showSystem, selected) {
        val q = search.trim().lowercase()
        apps.filter {
            (showSystem || !it.isSystem || it.packageName in selectedSet) &&
                (q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q))
        }.sortedWith(compareByDescending<AppListItem> { it.packageName in selectedSet }.thenBy { it.label.lowercase() })
    }
    Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape = AppShapes.lg,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp)) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = onSearch,
                    placeholder = { Text(UiText.get(R.string.ui_poisk)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                if (search.isNotEmpty()) {
                    IconButton(onClick = { onSearch("") }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = UiText.get(R.string.ui_ochistit), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onToggleSystem) {
                Text(UiText.get(R.string.ui_sistemnye, if (showSystem) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)), style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.weight(1f))
            if (selected.isNotEmpty()) {
                TextButton(onClick = onClear) { Text(UiText.get(R.string.ui_snyat_vse), style = MaterialTheme.typography.labelSmall) }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(filtered, key = { it.packageName }) { item ->
                val checked = item.packageName in selectedSet
                Surface(
                    shape = AppShapes.lg,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().tactileClick { onToggle(item.packageName) },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (item.icon != null) {
                            Image(item.icon, contentDescription = null, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(item.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            modifier = Modifier.size(20.dp)
                                .background(if (checked) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                                .border(1.5.dp, if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InputRow(value: String, onValue: (String) -> Unit, placeholder: String, onAdd: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            placeholder = { Text(placeholder) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAdd) {
            Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit))
            Text(UiText.get(R.string.ui_dobavit))
        }
    }
}

@Composable
fun ListRow(value: String, onDelete: () -> Unit) {
    Surface(
        shape = AppShapes.lg,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit)) }
        }
    }
}

fun exportSplitToClipboard(ctx: Context, routing: SplitTunnel) {
    val obj = JSONObject()
        .put("mode", routing.mode)
        .put("packages", JSONArray(routing.packages))
        .put("cidrs", JSONArray(routing.cidrs))
        .put("domains", JSONArray(routing.domains))
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("FrameCraft Routing", obj.toString(2)))
    Toast.makeText(ctx, UiText.get(R.string.ui_pravila_marshrutizatsii_skopirovany), Toast.LENGTH_SHORT).show()
}

fun importSplitFromClipboard(ctx: Context): SplitTunnel? {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: return null
    return runCatching { SplitTunnel.fromJson(JSONObject(text)) }.getOrNull()
}
