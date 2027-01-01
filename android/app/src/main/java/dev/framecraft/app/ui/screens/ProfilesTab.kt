package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
fun ProfilesTab(
    vm: AppViewModel,
    onAddLink: () -> Unit,
    onCreateNew: () -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (Profile) -> Unit,
    onApplied: () -> Unit,
    section: String = "keys",
    onSectionChange: (String) -> Unit = {},
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val pings by vm.pings.collectAsStateWithLifecycle()
    val pinging by vm.pinging.collectAsStateWithLifecycle()

    var showMenu by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Profile?>(null) }
    var pendingGroupDelete by remember { mutableStateOf<String?>(null) }
    var renameGroup by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(setOf<String>()) }

    val ctx = LocalContext.current
    var catalog by remember(cfg.profiles, cfg.activeId) { mutableStateOf(dev.framecraft.app.data.DnsCatalog.load(ctx)) }
    val mode = cfg.settings.netMode
    val bridgesMode = mode == "tor"
    val dnsMode = mode == "dns"
    val tunnelMode = !bridgesMode && !dnsMode && mode != "base"
    val visibleProfiles = when {
        dnsMode -> cfg.profiles.filter { it.compatibleWithMode("dns") }
        tunnelMode -> cfg.profiles.filter { it.compatibleWithMode("tunnel") }
        else -> emptyList()
    }
    val torProfiles = cfg.profiles.filter { it.compatibleWithMode("tor") }
    val torGroupCount = torProfiles.map { it.torBridgeGroup }.filter { it.isNotBlank() }.distinct().size
    val subtitle = when {
        dnsMode && section == "resolvers" -> UiText.get(R.string.ui_presety_rezolverov_417769, catalog.resolvers.size)
        bridgesMode -> UiText.get(R.string.ui_mostov_grupp, torProfiles.size, torGroupCount)
        dnsMode -> UiText.get(R.string.ui_dns_profiley, visibleProfiles.size)
        else -> UiText.get(R.string.ui_profiley, visibleProfiles.size)
    }
    val shownActiveId = cfg.activeId.takeIf { id -> visibleProfiles.any { it.id == id } }
        ?: visibleProfiles.firstOrNull()?.id.orEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppScreenHeader(title = UiText.get(R.string.ui_profili), subtitle = subtitle, showTitle = false) {
                androidx.compose.material3.TextButton(onClick = { vm.pingAllProfiles() }) {
                    Text(UiText.get(R.string.ui_proverit), fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = {
                    if (bridgesMode) vm.refreshAutoBridges(ctx) else vm.autoPickBestProfile()
                }) {
                    Icon(
                        Icons.Rounded.NetworkCheck,
                        contentDescription = UiText.get(R.string.ui_vybrat_luchshiy_po_pingu),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { if (bridgesMode) showGroupDialog = true else onAddLink() }) {
                    Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_profil), tint = MaterialTheme.colorScheme.primary)
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = UiText.get(R.string.ui_deystviya), tint = MaterialTheme.colorScheme.primary)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (dnsMode) UiText.get(R.string.ui_import_dns_klyucha) else UiText.get(R.string.ui_import_ssylki)) },
                            onClick = { showMenu = false; onAddLink() },
                        )
                        DropdownMenuItem(
                            text = { Text(UiText.get(R.string.ui_proverit_vse_pingom)) },
                            onClick = { showMenu = false; vm.pingAllProfiles() },
                        )
                        if (tunnelMode) {
                            DropdownMenuItem(
                                text = { Text(UiText.get(R.string.ui_sozdat_profil_vruchnuyu)) },
                                onClick = { showMenu = false; onCreateNew() },
                            )
                        }
                        if (bridgesMode) {
                            DropdownMenuItem(
                                text = { Text(UiText.get(R.string.ui_sozdat_gruppu_mostov)) },
                                onClick = { showMenu = false; showGroupDialog = true },
                            )
                        }
                    }
                }
            }

            if (dnsMode) {
                dev.framecraft.app.ui.components.SegmentedModeSwitch(
                    options = listOf(
                        dev.framecraft.app.ui.components.SwitchOption("keys", UiText.get(R.string.ui_dns_klyuchi)),
                        dev.framecraft.app.ui.components.SwitchOption("resolvers", UiText.get(R.string.ui_presety_rezolverov)),
                    ),
                    selected = section,
                    onSelect = { onSectionChange(it) },
                )
            }

            if (dnsMode && section == "resolvers") {
                ProfileResolversSection(vm = vm, catalog = catalog, onCatalogChange = { catalog = it })
            } else if (bridgesMode) {
                BridgeGroupsList(
                    cfg = cfg,
                    expanded = expanded,
                    onToggle = { g -> expanded = if (g in expanded) expanded - g else expanded + g },
                    onRenameGroup = { renameGroup = it },
                    onDeleteGroup = { pendingGroupDelete = it },
                    onSelect = { p -> select(vm, p, onApplied) },
                    onEdit = onEdit,
                    onDeleteProfile = { pendingDelete = it },
                    pings = pings,
                    pinging = pinging,
                    onPingProfile = { vm.pingBridge(it) },
                    onRefreshAuto = { vm.refreshAutoBridges(ctx) },
                    onClearAuto = { vm.clearAutoBridges() },
                )
            } else if (visibleProfiles.isEmpty()) {
                AppSectionCard {
                    Text(
                        if (dnsMode) UiText.get(R.string.ui_dns_profiley_poka_net) else UiText.get(R.string.ui_profiley_poka_net),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (dnsMode) UiText.get(R.string.ui_importiruyte_dns_klyuch) else UiText.get(R.string.ui_importiruyte_ssylku_ili_sozdayte_profil),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppSecondaryButton(
                            text = UiText.get(R.string.ui_import),
                            onClick = onAddLink,
                            modifier = Modifier.weight(1f),
                        )
                        if (tunnelMode) {
                            AppSecondaryButton(
                                text = UiText.get(R.string.ui_sozdat),
                                onClick = onCreateNew,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    item(key = "vpn-header") {
                        SectionHeader(if (dnsMode) UiText.get(R.string.ui_dns_profili) else UiText.get(R.string.ui_profili), visibleProfiles.size)
                    }
                    items(visibleProfiles, key = { it.id }) { p ->
                        ProfileCard(
                            profile = p,
                            isActive = isActive(shownActiveId, visibleProfiles, p),
                            pingText = pings[p.id],
                            isPinging = pinging.contains(p.id),
                            onSelect = { select(vm, p, onApplied) },
                            onPing = { vm.pingProfile(p) },
                            onEdit = { onEdit(p) },
                            onExport = { onExport(p) },
                            onDuplicate = {
                                vm.saveProfile(p.copy(id = java.util.UUID.randomUUID().toString(), name = UiText.get(R.string.ui_kopiya, p.name.ifBlank { p.server.host })))
                            },
                            onDelete = { pendingDelete = p },
                        )
                    }
                }
            }
        }
    }

    ProfileDeleteDialog(vm = vm, pending = pendingDelete, onDismiss = { pendingDelete = null })
    BridgeGroupDeleteDialog(vm = vm, group = pendingGroupDelete, onDismiss = { pendingGroupDelete = null })
    BridgeGroupRenameDialog(vm = vm, group = renameGroup, onDismiss = { renameGroup = null })
    if (showGroupDialog) {
        BridgeGroupCreateDialog(vm = vm, onDismiss = { showGroupDialog = false })
    }
}

private fun isActive(activeId: String, all: List<Profile>, p: Profile): Boolean =
    activeId == p.id || (activeId.isBlank() && all.firstOrNull()?.id == p.id)

private fun select(vm: AppViewModel, p: Profile, onApplied: () -> Unit) {
    vm.setActive(p.id)
    vm.notify(UiText.get(R.string.ui_vybran_profil, p.name.ifBlank { p.server.host }))
    onApplied()
}
