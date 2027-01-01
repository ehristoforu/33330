package dev.framecraft.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.R
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.screens.BaseTab
import dev.framecraft.app.ui.screens.DnsTab
import dev.framecraft.app.ui.screens.ExceptionsTab
import dev.framecraft.app.ui.screens.LogsTab
import dev.framecraft.app.ui.screens.ProfilesTab
import dev.framecraft.app.ui.screens.TgProxyTab
import dev.framecraft.app.ui.screens.TorTab
import dev.framecraft.app.ui.screens.TunnelTab

@Composable
internal fun FrameCraftTabContent(
    tab: Int,
    vm: AppViewModel,
    netMode: String,
    profilesSection: String,
    onProfilesSectionChange: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onShowImport: () -> Unit,
    onEditProfile: (Profile) -> Unit,
    onExportProfile: (Profile) -> Unit,
    onSelectTab: (Int) -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
    onShowDiagnostics: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        when (tab) {
            -1 -> TgProxyTab(vm = vm)
            0 -> if (netMode == "base") {
                BaseTab(
                    vm = vm,
                    onConnect = onConnect,
                    onDisconnect = onDisconnect,
                )
            } else if (netMode == "dns") {
                DnsTab(
                    vm = vm,
                    onConnect = onConnect,
                    onDisconnect = onDisconnect,
                    onOpenProfiles = { onProfilesSectionChange("keys"); onSelectTab(2) },
                    onOpenResolvers = { onProfilesSectionChange("resolvers"); onSelectTab(2) },
                )
            } else if (netMode == "tor") {
                TorTab(
                    vm = vm,
                    onConnect = onConnect,
                    onDisconnect = onDisconnect,
                    onOpenGroups = { onSelectTab(2) },
                )
            } else {
                TunnelTab(
                    vm = vm,
                    onConnect = onConnect,
                    onDisconnect = onDisconnect,
                    onAddLink = onShowImport,
                    onEditProfile = onEditProfile,
                    onOpenProfiles = { onSelectTab(2) },
                    onVkLogin = onVkLogin,
                    onMaxLogin = onMaxLogin,
                )
            }
            2 -> ProfilesTab(
                vm = vm,
                onAddLink = onShowImport,
                onCreateNew = { onEditProfile(Profile(name = UiText.get(R.string.ui_novyy_profil), protocol = "")) },
                onEdit = onEditProfile,
                onExport = onExportProfile,
                onApplied = { onSelectTab(0) },
                section = profilesSection,
                onSectionChange = onProfilesSectionChange,
            )
            3 -> ExceptionsTab(vm = vm)
            else -> LogsTab(vm = vm, onOpenDiagnostics = { onShowDiagnostics(true) })
        }
    }
}
