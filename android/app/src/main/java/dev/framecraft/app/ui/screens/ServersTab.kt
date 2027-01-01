package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.theme.AppShapes

private sealed class ServerRoute {
    object List : ServerRoute()
    object NewServer : ServerRoute()
    data class Group(val groupId: String) : ServerRoute()
    data class Overview(val hostId: String) : ServerRoute()
    data class Clients(val hostId: String) : ServerRoute()
    data class Deploy(val hostId: String?, val kind: String) : ServerRoute()
}

private val ServerRouteSaver = Saver<ServerRoute, List<String>>(
    save = {
        when (it) {
            is ServerRoute.List -> listOf("list")
            is ServerRoute.NewServer -> listOf("new")
            is ServerRoute.Group -> listOf("group", it.groupId)
            is ServerRoute.Overview -> listOf("overview", it.hostId)
            is ServerRoute.Clients -> listOf("clients", it.hostId)
            is ServerRoute.Deploy -> listOf("deploy", it.hostId.orEmpty(), it.kind)
        }
    },
    restore = {
        when (it.getOrNull(0)) {
            "new" -> ServerRoute.NewServer
            "group" -> ServerRoute.Group(it.getOrElse(1) { "" })
            "overview" -> ServerRoute.Overview(it.getOrElse(1) { "" })
            "clients" -> ServerRoute.Clients(it.getOrElse(1) { "" })
            "deploy" -> ServerRoute.Deploy(it.getOrNull(1)?.ifEmpty { null }, it.getOrElse(2) { DeployKinds.QWDTT })
            else -> ServerRoute.List
        }
    },
)

@Composable
fun ServersTab(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    var route by rememberSaveable(stateSaver = ServerRouteSaver) { mutableStateOf<ServerRoute>(ServerRoute.List) }

    BackHandler(enabled = route !is ServerRoute.List) {
        route = when (val r = route) {
            is ServerRoute.NewServer -> ServerRoute.List
            is ServerRoute.Group -> ServerRoute.List
            is ServerRoute.Clients -> ServerRoute.Overview(r.hostId)
            is ServerRoute.Deploy -> r.hostId?.let { ServerRoute.Overview(it) } ?: ServerRoute.List
            is ServerRoute.Overview -> {
                val h = cfg.managedHosts.firstOrNull { it.id == r.hostId }
                if (h != null && h.groupId.isNotBlank()) ServerRoute.Group(h.groupId) else ServerRoute.List
            }
            is ServerRoute.List -> ServerRoute.List
        }
    }

    Crossfade(targetState = route, label = "servers_route") { current ->
        when (current) {
            is ServerRoute.List -> ServerListScreen(
                hosts = cfg.managedHosts,
                onOpen = { host ->
                    route = if (host.groupId.isNotBlank()) ServerRoute.Group(host.groupId) else ServerRoute.Overview(host.id)
                },
                onAdd = { route = ServerRoute.NewServer },
            )
            is ServerRoute.NewServer -> ServerCreateScreen(
                vm = vm,
                onBack = { route = ServerRoute.List },
                onCreated = { groupId -> route = ServerRoute.Group(groupId) },
            )
            is ServerRoute.Group -> {
                val members = cfg.managedHosts.filter { it.groupId == current.groupId }
                if (members.isEmpty()) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    ServerGroupOverviewScreen(
                        vm = vm,
                        groupId = current.groupId,
                        members = members,
                        onBack = { route = ServerRoute.List },
                        onOpenHost = { id -> route = ServerRoute.Overview(id) },
                        onDeploy = { id ->
                            val h = members.firstOrNull { it.id == id }
                            if (h != null) route = ServerRoute.Deploy(h.id, h.kind)
                        },
                        onClients = { id -> route = ServerRoute.Clients(id) },
                    )
                }
            }
            is ServerRoute.Overview -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    ServerOverviewScreen(
                        vm = vm,
                        host = host,
                        onBack = {
                            route = if (host.groupId.isNotBlank()) ServerRoute.Group(host.groupId) else ServerRoute.List
                        },
                        onOpenClients = { route = ServerRoute.Clients(host.id) },
                        onDeploy = { route = ServerRoute.Deploy(host.id, host.kind) },
                    )
                }
            }
            is ServerRoute.Clients -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    val siblings = if (host.groupId.isNotBlank()) cfg.managedHosts.filter { it.groupId == host.groupId } else emptyList()
                    ServerClientsScreen(
                        vm = vm,
                        initialHost = host,
                        siblings = siblings,
                        onBack = { route = ServerRoute.Overview(host.id) },
                    )
                }
            }
            is ServerRoute.Deploy -> {
                val existing = current.hostId?.let { id -> cfg.managedHosts.firstOrNull { it.id == id } }
                ServerDeployScreen(
                    vm = vm,
                    initial = existing ?: DeployKinds.defaults(current.kind),
                    isNew = existing == null,
                    onBack = { route = existing?.let { ServerRoute.Overview(it.id) } ?: ServerRoute.List },
                    onInstalled = { id -> route = ServerRoute.Overview(id) },
                )
            }
        }
    }
}
