package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import androidx.lifecycle.viewModelScope
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.ManagedClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.refreshServerClientsImpl(host: ManagedHost) {
    viewModelScope.launch {
        _adminBusy.value = true
        _adminError.value = null
        val res = withContext(Dispatchers.IO) { DeployAdmin.list(host) }
        res.onSuccess { _adminClients.value = it }
            .onFailure { _adminError.value = it.message ?: UiText.get(R.string.ui_oshibka_polucheniya_spiska_klientov) }
        _adminBusy.value = false
    }
}

internal fun AppViewModel.createServerClientImpl(
    host: ManagedHost,
    label: String,
    hashes: String,
    days: Int,
    maxDevices: Int,
    password: String,
    docUrl: String = "",
    onDone: (Boolean) -> Unit = {},
) {
    viewModelScope.launch {
        _adminBusy.value = true
        _adminError.value = null
        val res = withContext(Dispatchers.IO) {
            DeployAdmin.create(host, label, hashes, days, maxDevices, password, docUrl)
        }
        res.onSuccess { link ->
            _message.value = if (link.isNotBlank()) UiText.get(R.string.ui_klient_sozdan_ssylka_gotova) else UiText.get(R.string.ui_klient_sozdan)
            refreshServerClients(host)
            if (link.isNotBlank()) addFromLink(link)
            onDone(true)
        }.onFailure {
            _adminError.value = it.message
            _adminBusy.value = false
            onDone(false)
        }
    }
}

internal fun AppViewModel.updateServerClientImpl(
    host: ManagedHost,
    client: ManagedClient,
    label: String,
    hashes: String,
    days: Int,
    maxDevices: Int,
    newPassword: String = "",
    disabled: Boolean? = null,
    onDone: (Boolean) -> Unit = {},
) {
    viewModelScope.launch {
        _adminBusy.value = true
        _adminError.value = null
        val res = withContext(Dispatchers.IO) {
            DeployAdmin.update(host, client, label, hashes, days, maxDevices, newPassword, disabled)
        }
        res.onSuccess { refreshServerClients(host); onDone(true) }
            .onFailure {
                _adminError.value = it.message
                _adminBusy.value = false
                onDone(false)
            }
    }
}

internal fun AppViewModel.deleteServerClientImpl(host: ManagedHost, client: ManagedClient) {
    viewModelScope.launch {
        _adminBusy.value = true
        _adminError.value = null
        val res = withContext(Dispatchers.IO) { DeployAdmin.delete(host, client) }
        res.onSuccess {
            _message.value = UiText.get(R.string.ui_klient_udalen)
            refreshServerClients(host)
        }.onFailure {
            _adminError.value = it.message
            _adminBusy.value = false
        }
    }
}

internal fun AppViewModel.unbindServerClientImpl(host: ManagedHost, client: ManagedClient, deviceId: String) {
    viewModelScope.launch {
        _adminBusy.value = true
        val res = withContext(Dispatchers.IO) { DeployAdmin.unbind(host, client, deviceId) }
        res.onSuccess { refreshServerClients(host) }
            .onFailure {
                _adminError.value = it.message
                _adminBusy.value = false
            }
    }
}

internal fun AppViewModel.serverClientLinkImpl(host: ManagedHost, client: ManagedClient, onLink: (String) -> Unit) {
    viewModelScope.launch {
        _adminBusy.value = true
        val res = withContext(Dispatchers.IO) { DeployAdmin.link(host, client) }
        _adminBusy.value = false
        res.onSuccess(onLink).onFailure { _adminError.value = it.message }
    }
}
