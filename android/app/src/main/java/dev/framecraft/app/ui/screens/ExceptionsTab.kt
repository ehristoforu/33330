package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import dev.framecraft.app.data.DomainRuleError
import dev.framecraft.app.data.DomainRuleOutcome
import dev.framecraft.app.data.RoutingPreset
import dev.framecraft.app.data.RoutingPresets
import dev.framecraft.app.data.SplitTunnel
import dev.framecraft.app.tunnel.BypassRoutes
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun ExceptionsTab(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val routing = cfg.settings.routing
    var pane by rememberSaveable { mutableStateOf("apps") }
    var search by remember { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var newDomain by remember { mutableStateOf("") }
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
                            d.toBitmap(48, 48).asImageBitmap()
                        }.getOrNull()
                        AppListItem(pm.getApplicationLabel(info).toString(), info.packageName, isSys, bmp)
                    }
                    .sortedBy { it.label.lowercase() }
            }
            AppIconCache.cached = loaded
            apps = loaded
            loadingApps = false
        }
    }

    val mode = routing.mode
    val selectedApps = routing.packages
    val cidrs = routing.cidrs
    val domains = routing.domains

    fun persist(next: SplitTunnel) {
        vm.updateSettings { it.copy(routing = next) }
    }

    fun updateMode(nextMode: String) {
        persist(routing.copy(mode = nextMode))
    }

    fun toggleApp(pkg: String) {
        val next = if (pkg in routing.packages) routing.packages - pkg else routing.packages + pkg
        persist(routing.copy(packages = next))
    }

    fun togglePreset(preset: RoutingPreset) {
        val current = cfg.settings.routing
        val next = if (RoutingPresets.contains(current, preset)) {
            RoutingPresets.without(current, preset)
        } else {
            RoutingPresets.apply(current, preset)
        }
        persist(next)
        vm.notify(if (RoutingPresets.contains(next, preset)) UiText.get(R.string.ui_preset_dobavlen, preset.name) else UiText.get(R.string.ui_preset_ubran, preset.name))
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = UiText.get(R.string.ui_marshrutizatsiya),
            subtitle = "",
        ) {
            TextButton(onClick = {
                exportSplitToClipboard(ctx, routing)
                vm.notify(UiText.get(R.string.ui_pravila_skopirovany))
            }) { Text(UiText.get(R.string.ui_eksport)) }
            TextButton(onClick = {
                importSplitFromClipboard(ctx)?.let { st ->
                    persist(st)
                    vm.notify(UiText.get(R.string.ui_pravila_importirovany))
                } ?: vm.notify(UiText.get(R.string.ui_v_bufere_net_json_pravil))
            }) { Text(UiText.get(R.string.ui_import)) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ProtocolChip(UiText.get(R.string.ui_ves_trafik), mode == "off", modifier = Modifier.weight(1f)) { updateMode("off") }
            ProtocolChip(UiText.get(R.string.ui_tolko_vybrannye), mode == "include", modifier = Modifier.weight(1f)) { updateMode("include") }
            ProtocolChip(UiText.get(R.string.ui_krome_vybrannyh), mode == "exclude", modifier = Modifier.weight(1f)) { updateMode("exclude") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(UiText.get(R.string.ui_presety), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            RoutingPresets.presets.forEach { preset ->
                ProtocolChip(preset.name, RoutingPresets.contains(routing, preset)) { togglePreset(preset) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ProtocolChip(UiText.get(R.string.ui_prilozheniya, selectedApps.size), pane == "apps", modifier = Modifier.weight(1f)) { pane = "apps" }
            ProtocolChip("IP (${cidrs.size})", pane == "ip", modifier = Modifier.weight(1f)) { pane = "ip" }
            ProtocolChip(UiText.get(R.string.ui_domeny, domains.size), pane == "domains", modifier = Modifier.weight(1f)) { pane = "domains" }
        }


        if (pane == "apps") AppsPane(
            apps = apps,
            loading = loadingApps,
            selected = selectedApps,
            search = search,
            onSearch = { search = it },
            showSystem = showSystem,
            onToggleSystem = { showSystem = !showSystem },
            onToggle = { toggleApp(it) },
            onClear = { persist(routing.copy(packages = emptyList())) },
        ) else if (pane == "domains") {
            Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InputRow(
                    value = newDomain,
                    onValue = { newDomain = it },
                    placeholder = UiText.get(R.string.ui_example_ru_ili_ru),
                    onAdd = {
                        val outcome = RoutingPresets.addDomain(domains, newDomain)
                        val added = outcome.domain
                        if (added != null) {
                            persist(routing.copy(domains = domains + added))
                        } else {
                            vm.notify(domainRuleMessage(outcome))
                        }
                        newDomain = ""
                    },
                )
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(domains, key = { it }) { domain ->
                        ListRow(domain, onDelete = { persist(routing.copy(domains = domains - domain)) })
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InputRow(
                    value = newCidr,
                    onValue = { newCidr = it },
                    placeholder = UiText.get(R.string.ui_10_0_0_0_8_ili_2a00_32),
                    onAdd = {
                        val clean = newCidr.trim()
                        if (BypassRoutes.parseOne(clean) == null) {
                            vm.notify(UiText.get(R.string.ui_nekorrektnyy_ip_cidr))
                        } else if (clean !in cidrs) {
                            persist(routing.copy(cidrs = cidrs + clean))
                        }
                        newCidr = ""
                    },
                )
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(cidrs, key = { it }) { cidr ->
                        ListRow(cidr, onDelete = { persist(routing.copy(cidrs = cidrs - cidr)) })
                    }
                }
            }
        }
    }
}

private fun domainRuleMessage(outcome: DomainRuleOutcome): String = when (outcome.error) {
    DomainRuleError.INVALID -> UiText.get(R.string.ui_nekorrektnyy_domen)
    DomainRuleError.DUPLICATE -> UiText.get(R.string.ui_domen_uzhe_dobavlen)
    DomainRuleError.CONFLICT -> UiText.get(R.string.ui_domen_uzhe_ohvachen_pravilom, outcome.existing.orEmpty())
    DomainRuleError.LIMIT -> UiText.get(R.string.ui_limit_domenov, RoutingPresets.MAX_DOMAIN_RULES)
    null -> UiText.get(R.string.ui_domen_ne_dobavlen)
}
