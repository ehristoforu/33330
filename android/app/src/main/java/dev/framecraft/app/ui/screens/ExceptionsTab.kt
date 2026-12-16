package dev.framecraft.app.ui.screens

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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.RoutingPresets
import dev.framecraft.app.data.SplitTunnel
import dev.framecraft.app.tunnel.BypassRoutes
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class AppListItem(
    val label: String,
    val packageName: String,
    val isSystem: Boolean,
    val icon: ImageBitmap?,
)

private object AppIconCache {
    var cached: List<AppListItem>? = null
}

@Composable
fun ExceptionsTab(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val routing = cfg.settings.routing

    var pane by rememberSaveable { mutableStateOf("apps") }
    var newDomain by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(true) }
    var newCidr by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf(AppIconCache.cached ?: emptyList()) }
    var loadingApps by remember { mutableStateOf(AppIconCache.cached == null) }

    LaunchedEffect(Unit) {
        if (AppIconCache.cached == null) {
            val loaded = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                pm.getInstalledApplications(0)
                    .filter { it.packageName != ctx.packageName }
                    .map { info ->
                        val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        val bmp = runCatching {
                            val d: Drawable = pm.getApplicationIcon(info)
                            d.toBitmap(72, 72).asImageBitmap()
                        }.getOrNull()
                        AppListItem(
                            label = pm.getApplicationLabel(info).toString(),
                            packageName = info.packageName,
                            isSystem = isSys,
                            icon = bmp,
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
            AppIconCache.cached = loaded
            apps = loaded
            loadingApps = false
        }
    }

    var mode by remember(routing) { mutableStateOf(routing.mode) }
    var selectedApps by remember(routing) { mutableStateOf(routing.packages.toSet()) }
    var cidrs by remember(routing) { mutableStateOf(routing.cidrs) }
    var domains by remember(routing) { mutableStateOf(routing.domains) }

    fun persist(
        nextMode: String = mode,
        nextApps: Set<String> = selectedApps,
        nextCidrs: List<String> = cidrs,
        nextDomains: List<String> = domains,
    ) {
        vm.updateSettings {
            it.copy(routing = SplitTunnel(nextMode, nextApps.toList(), nextCidrs, nextDomains))
        }
    }

    fun applyPreset(preset: dev.framecraft.app.data.RoutingPreset) {
        val next = RoutingPresets.apply(SplitTunnel(mode, selectedApps.toList(), cidrs, domains), preset)
        mode = next.mode
        selectedApps = next.packages.toSet()
        cidrs = next.cidrs
        domains = next.domains
        persist(next.mode, next.packages.toSet(), next.cidrs, next.domains)
        vm.notify("Пресет «${preset.name}» добавлен")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Маршрутизация",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Общие правила для Base, Tor и Turn",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row {
                IconButton(onClick = { exportSplitToClipboard(ctx, routing) }) {
                        Icon(Icons.Filled.Upload, contentDescription = "Экспорт JSON", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = {
                        importSplitFromClipboard(ctx)?.let { st ->
                            mode = st.mode
                            selectedApps = st.packages.toSet()
                            cidrs = st.cidrs
                            domains = st.domains
                            persist(st.mode, st.packages.toSet(), st.cidrs, st.domains)
                            vm.notify("Правила маршрутизации импортированы")
                        } ?: vm.notify("В буфере нет JSON правил маршрутизации")
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = "Импорт JSON", tint = MaterialTheme.colorScheme.primary)
                    }
            }
        }

        SegmentedModeSwitch(
            options = listOf(
                SwitchOption("apps", "Приложения (${selectedApps.size})"),
                SwitchOption("cidrs", "IP / CIDR (${cidrs.size})"),
                SwitchOption("domains", "Домены (${domains.size})"),
            ),
            selected = pane,
            onSelect = { pane = it },
        )

        fun togglePreset(preset: dev.framecraft.app.data.RoutingPreset) {
            val cur = SplitTunnel(mode, selectedApps.toList(), cidrs, domains)
            if (RoutingPresets.contains(cur, preset)) {
                val next = RoutingPresets.without(cur, preset)
                mode = if (next.packages.isEmpty() && next.cidrs.isEmpty() && next.domains.isEmpty()) "off" else next.mode
                selectedApps = next.packages.toSet()
                cidrs = next.cidrs
                domains = next.domains
                persist(mode, next.packages.toSet(), next.cidrs, next.domains)
            } else {
                applyPreset(preset)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Пресеты РФ",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RoutingPresets.presets.forEach { preset ->
                val on = RoutingPresets.contains(SplitTunnel(mode, selectedApps.toList(), cidrs, domains), preset)
                ProtocolChip(preset.name, on) { togglePreset(preset) }
            }
        }

        if (pane == "apps") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    ProtocolChip("Весь трафик", mode == "off", modifier = Modifier.weight(1f)) {
                        mode = "off"; persist(nextMode = "off")
                    }
                    ProtocolChip("Только эти", mode == "include", modifier = Modifier.weight(1f)) {
                        mode = "include"; persist(nextMode = "include")
                    }
                    ProtocolChip("Исключить", mode == "exclude", modifier = Modifier.weight(1f)) {
                        mode = "exclude"; persist(nextMode = "exclude")
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Box(modifier = Modifier.weight(1f).padding(vertical = 7.dp)) {
                            if (search.isEmpty()) {
                                Text("Поиск приложений", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            BasicTextField(
                                value = search,
                                onValueChange = { search = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (search.isNotEmpty()) {
                            IconButton(onClick = { search = "" }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Очистить", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Всего ${apps.size} · выбрано ${selectedApps.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectedApps.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                selectedApps = emptySet()
                                persist(nextApps = emptySet())
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                        ) { Text("Снять", style = MaterialTheme.typography.labelSmall) }
                    }
                    TextButton(
                        onClick = { showSystem = !showSystem },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            "Системные: ${if (showSystem) "вкл" else "выкл"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (showSystem) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (loadingApps) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val filtered = remember(apps, search, showSystem, selectedApps) {
                    val q = search.trim().lowercase()
                    apps.filter {
                        (showSystem || !it.isSystem || selectedApps.contains(it.packageName)) &&
                            (q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q))
                    }.sortedWith(compareByDescending<AppListItem> { selectedApps.contains(it.packageName) }.thenBy { it.label.lowercase() })
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(bottom = 6.dp),
                ) {
                    items(filtered, key = { it.packageName }) { item ->
                        val checked = selectedApps.contains(item.packageName)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val next = if (checked) selectedApps - item.packageName else selectedApps + item.packageName
                                    selectedApps = next
                                    persist(nextApps = next)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (item.icon != null) {
                                    Image(
                                        bitmap = item.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(28.dp),
                                    )
                                    Spacer(Modifier.width(7.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = item.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .background(if (checked) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                                        .border(1.5.dp, if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (checked) {
                                        Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (pane == "domains") {
            AppSectionCard(
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Домены мимо туннеля", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Суффикс без точки (example.ru) или с точкой (.ru). Учитывается при разрешении имён.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newDomain,
                        onValueChange = { newDomain = it },
                        placeholder = { Text(".ru или yandex.ru") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val clean = RoutingPresets.normalizeDomain(newDomain)
                            if (clean == null) {
                                vm.notify("Некорректный домен")
                                return@Button
                            }
                            if (!domains.contains(clean)) {
                                val next = domains + clean
                                domains = next
                                persist(nextDomains = next)
                            }
                            newDomain = ""
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Добавить")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val next = (domains + RoutingPresets.ruDomains).distinct()
                            domains = next
                            persist(nextDomains = next)
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("+ Домены РФ") }
                    if (domains.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                domains = emptyList()
                                persist(nextDomains = emptyList())
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Очистить") }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(domains, key = { it }) { domain ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = domain,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = {
                                val next = domains.filterNot { it == domain }
                                domains = next
                                persist(nextDomains = next)
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                            }
                        }
                    }
                }
            }
        } else {
            AppSectionCard(
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("IPv4-подсети мимо туннеля", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Указанные IP/CIDR пойдут напрямую, минуя туннель (при следующем подключении).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newCidr,
                        onValueChange = { newCidr = it },
                        placeholder = { Text("192.168.0.0/16 или 1.2.3.4") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val clean = newCidr.trim()
                            if (BypassRoutes.parseOne(clean) == null) {
                                vm.notify("Некорректный IPv4 или CIDR")
                                return@Button
                            }
                            if (!cidrs.contains(clean)) {
                                val next = cidrs + clean
                                cidrs = next
                                persist(nextCidrs = next)
                            }
                            newCidr = ""
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Добавить")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val rfc1918 = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
                            val next = (cidrs + rfc1918).distinct()
                            cidrs = next
                            persist(nextCidrs = next)
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("+ Локальные сети (LAN)") }
                    if (cidrs.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                cidrs = emptyList()
                                persist(nextCidrs = emptyList())
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Очистить") }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(cidrs, key = { it }) { cidr ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = cidr,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = {
                                val next = cidrs.filterNot { it == cidr }
                                cidrs = next
                                persist(nextCidrs = next)
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun exportSplitToClipboard(ctx: Context, routing: SplitTunnel) {
    val obj = JSONObject()
        .put("mode", routing.mode)
        .put("packages", JSONArray(routing.packages))
        .put("cidrs", JSONArray(routing.cidrs))
        .put("domains", JSONArray(routing.domains))
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("FrameCraft Routing", obj.toString(2)))
    Toast.makeText(ctx, "Правила маршрутизации скопированы", Toast.LENGTH_SHORT).show()
}

private fun importSplitFromClipboard(ctx: Context): SplitTunnel? {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: return null
    return runCatching { SplitTunnel.fromJson(JSONObject(text)) }.getOrNull()
}
