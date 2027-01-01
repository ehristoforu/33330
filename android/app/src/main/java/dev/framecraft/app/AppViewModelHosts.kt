package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployBundle
import dev.framecraft.app.deploy.DeployEngine
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.deploy.DeployOutcome
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.launch

internal fun AppViewModel.saveHostImpl(h: ManagedHost) {
    if (h.groupId.isNotBlank()) {
        val now = _cfg.value.managedHosts
        for (s in now) {
            if (s.id == h.id || s.groupId != h.groupId) continue
            store.upsertHost(
                s.copy(
                    host = h.host,
                    sshPort = h.sshPort,
                    sshUser = h.sshUser,
                    sshPassword = h.sshPassword,
                    sshKey = h.sshKey,
                    keyPassword = h.keyPassword,
                    sudoPassword = h.sudoPassword,
                    hostPin = h.hostPin.ifBlank { s.hostPin },
                    groupName = h.groupName.ifBlank { s.groupName },
                ),
            )
        }
    }
    store.upsertHost(h)
    _cfg.value = store.load()
}

internal fun AppViewModel.deleteHostImpl(id: String) {
    _cfg.value = store.removeHost(id)
}

internal fun AppViewModel.createServerGroupImpl(
    name: String,
    host: String,
    sshPort: Int,
    sshUser: String,
    sshPassword: String,
    sshKey: String,
    keyPassword: String,
    sudoPassword: String,
    kinds: List<String>,
): String {
    val groupId = java.util.UUID.randomUUID().toString()
    val groupName = name.trim().ifBlank { host.trim() }
    var created = emptyList<ManagedHost>()
    for (kind in kinds.distinct()) {
        if (DeployBundle.conflicts(kind, created) != null) continue
        val base = DeployKinds.defaults(kind).copy(
            groupId = groupId,
            groupName = groupName,
            name = "$groupName · ${DeployKinds.title(kind)}",
            host = host.trim(),
            sshPort = sshPort,
            sshUser = sshUser.trim().ifBlank { "root" },
            sshPassword = sshPassword,
            sshKey = sshKey,
            keyPassword = keyPassword,
            sudoPassword = sudoPassword,
        )
        val module = DeployBundle.allocate(base, created)
        created += module
        saveHost(module)
    }
    if (created.isNotEmpty()) _message.value = UiText.get(R.string.ui_server_dobavlen_protokolov, created.size)
    return groupId
}

internal fun AppViewModel.addServerProtocolImpl(groupId: String, kind: String): String? {
    val members = _cfg.value.managedHosts.filter { it.groupId == groupId }
    val template = members.firstOrNull() ?: return null
    val error = DeployBundle.conflicts(kind, members)
    if (error != null) {
        _message.value = error
        return null
    }
    val module = DeployBundle.createModule(template, kind, members)
    saveHost(module)
    _message.value = UiText.get(R.string.ui_dobavlen_protokol, DeployKinds.title(kind))
    return module.id
}

internal fun AppViewModel.serverProtocolErrorImpl(groupId: String, kind: String): String? =
    DeployBundle.conflicts(kind, _cfg.value.managedHosts.filter { it.groupId == groupId })

internal fun AppViewModel.deployServerImpl(
    h: ManagedHost,
    uninstall: Boolean = false,
    removeData: Boolean = false,
    onDone: (DeployOutcome) -> Unit = {},
) {
    val ctx = getApplication<Application>()
    saveHost(h)
    val siblings = if (h.groupId.isNotBlank()) _cfg.value.managedHosts.filter { it.groupId == h.groupId } else emptyList()
    DeployEngine.start(ctx, h, uninstall, removeData, siblings) { outcome ->
        viewModelScope.launch {
            if (outcome.host != h) saveHost(outcome.host)
            if (outcome.ok) {
                val link = outcome.config.ifBlank { outcome.host.profileLink }
                if (uninstall) {
                    _message.value = outcome.message.ifBlank { UiText.get(R.string.ui_server_udalen) }
                } else if (link.isNotBlank()) {
                    val added = addFromLink(link)
                    _message.value = if (added) UiText.get(R.string.ui_profil_dobavlen_2e4a47, outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) })
                    else outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) }
                } else {
                    _message.value = outcome.message.ifBlank { UiText.get(R.string.ui_server_ustanovlen) }
                }
            } else {
                _message.value = UiText.get(R.string.ui_deploy_ne_udalsya, outcome.message)
            }
            onDone(outcome)
        }
    }
}

internal fun AppViewModel.cancelDeployImpl() = DeployEngine.cancel()

internal fun AppViewModel.runDiagnosticsImpl(ctx: Context) {
    val p = active()
    if (p == null || p.server.host.isBlank()) {
        _message.value = UiText.get(R.string.ui_snachala_vyberite_profil_s_serverom)
        return
    }
    CoreController.runDiagnostics(ctx, p)
}
