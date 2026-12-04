package dev.unitt.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.unitt.app.data.AppConfig
import dev.unitt.app.data.LinkParser
import dev.unitt.app.data.ManagedHost
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
import dev.unitt.app.deploy.DeployResult
import dev.unitt.app.deploy.SshDeployer
import dev.unitt.app.tunnel.CoreController
import dev.unitt.app.tunnel.CoreState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = UnittStore(app)
    private val _cfg = MutableStateFlow(store.load())
    val cfg: StateFlow<AppConfig> = _cfg
    val core: StateFlow<CoreState> = CoreController.state
    val logs = CoreController.logs
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _deployLog = MutableStateFlow("")
    val deployLog: StateFlow<String> = _deployLog

    fun clearMessage() { _message.value = null }

    fun notify(msg: String) { _message.value = msg }

    fun active(): Profile? {
        val c = _cfg.value
        return c.profiles.firstOrNull { it.id == c.activeId } ?: c.profiles.firstOrNull()
    }

    fun addFromLink(raw: String, passphrase: String = ""): Boolean {
        return runCatching {
            val p = LinkParser.parse(raw, passphrase)
            store.upsertProfile(p)
            _cfg.value = store.load()
            _message.value = "Профиль «${p.name}» добавлен"
            true
        }.getOrElse {
            _message.value = "Ссылка не распознана: ${it.message}"
            false
        }
    }

    fun saveProfile(p: Profile) {
        store.upsertProfile(p)
        _cfg.value = store.load()
    }

    fun deleteProfile(id: String) {
        _cfg.value = store.removeProfile(id)
    }

    fun saveAuthToken(kind: String, token: String) {
        var p = active()
        if (p == null) {
            p = Profile(name = if (kind == "max") "MAX" else "VK")
            saveProfile(p)
        }
        val updated = if (kind == "max") {
            p.copy(maxToken = token, provider = "max")
        } else {
            p.copy(vkAccessToken = token, provider = "vk")
        }
        saveProfile(updated)
        _message.value = if (kind == "max") "Токен MAX сохранён" else "Токен VK сохранён"
    }

    fun setActive(id: String) {
        _cfg.value = store.setActive(id)
    }

    fun setTheme(theme: String) {
        val c = _cfg.value
        store.save(c.copy(settings = c.settings.copy(theme = theme)))
        _cfg.value = store.load()
    }

    fun setLogLevel(level: String) {
        val c = _cfg.value
        store.save(c.copy(settings = c.settings.copy(logLevel = level)))
        _cfg.value = store.load()
    }

    fun saveHost(h: ManagedHost) {
        store.upsertHost(h)
        _cfg.value = store.load()
    }

    fun deleteHost(id: String) {
        _cfg.value = store.removeHost(id)
    }

    fun deploy(h: ManagedHost, password: String, onDone: (DeployResult) -> Unit) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _deployLog.value = "Подключение к ${h.host}…"
            val result = withContext(Dispatchers.IO) {
                SshDeployer.deploy(
                    ctx, h, password,
                    rawPort = 56001,
                    dtlsPort = 56000,
                    dns = "1.1.1.1,1.0.0.1",
                )
            }
            _deployLog.value = result.log
            if (result.ok) {
                val updated = h.copy(hostPin = result.pin, version = result.version)
                saveHost(updated)
                // Create a profile for the deployed node.
                val p = Profile(
                    name = updated.name.ifBlank { updated.host },
                    server = dev.unitt.app.data.Server(
                        host = updated.host,
                        port = updated.dtlsPort,
                        rawPort = updated.rawPort,
                        password = updated.password,
                    ),
                    provider = "vk",
                )
                saveProfile(p)
                _message.value = "Сервер установлен. Профиль создан."
            } else {
                _message.value = "Деплой не удался: ${result.error}"
            }
            onDone(result)
        }
    }

    fun connect(ctx: Context, onReady: () -> Unit, onError: (String) -> Unit) {
        val p = active() ?: run {
            onError("Нет профиля. Добавьте ссылку unitt://.")
            return
        }
        CoreController.stop()
        CoreController.start(ctx, p, 9000) { ip, dns, mtu ->
            _message.value = "Туннель: $ip ($dns, MTU $mtu)"
            onReady()
        }
        _message.value = "Подключение…"
    }

    fun disconnect() {
        CoreController.stop()
        _message.value = "Отключено"
    }

    fun hostFor(profile: Profile): ManagedHost? =
        _cfg.value.managedHosts.firstOrNull { it.host == profile.server.host }
}
