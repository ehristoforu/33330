package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class MozillaUiState(
    val starting: Boolean = false,
    val ready: Boolean = false,
    val state: MozillaState? = null,
    val signIn: MozillaSignIn? = null,
    val error: String = "",
)

object MozillaService {
    private val processLock = Any()
    private val stateLock = Any()

    private val _state = MutableStateFlow(MozillaUiState())
    val state: StateFlow<MozillaUiState> = _state

    @Volatile private var launch: MozillaEngine.Launch? = null
    @Volatile private var client: MozillaClient? = null

    fun socksPort(): Int = launch?.socksPort ?: 0

    fun proxyAddress(): String = launch?.let { "127.0.0.1:${it.socksPort}" }.orEmpty()

    fun processAlive(): Boolean = launch?.process?.isAlive == true

    fun signInProxyAddress(): String = _state.value.state?.signInProxy.orEmpty()

    fun ensureStarted(context: Context): Result<Unit> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        val settings = FrameCraftStore(app).load().settings
        return runCatching {
            applyState(c.updateConfig(buildPatch(settings)))
        }.recordError()
    }

    fun refreshState(context: Context): Result<MozillaState> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching { refreshWith(c) }.recordError()
    }

    fun refreshServers(context: Context): Result<MozillaState> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        val refreshed = runCatching { c.refreshServers() }
        val stateResult = runCatching { refreshWith(c) }
        if (refreshed.isFailure) {
            val error = refreshed.exceptionOrNull()
            setUi { it.copy(error = error?.message.orEmpty().ifBlank { "ошибка обновления серверов" }) }
            return Result.failure(error ?: IllegalStateException("ошибка обновления серверов"))
        }
        return stateResult.recordError()
    }

    fun applySettings(context: Context, settings: AppSettings): Result<MozillaState> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val state = c.updateConfig(buildPatch(settings))
            applyState(state)
            state
        }.recordError()
    }

    fun connectVpn(context: Context, settings: AppSettings): Result<MozillaState> {
        val app = context.applicationContext ?: context
        ensureStarted(app).getOrElse { return Result.failure(it) }
        val c = client ?: return Result.failure(IllegalStateException("движок Mozilla не запущен"))
        return runCatching {
            val state = c.connect(90)
            applyState(state)
            state
        }.recordError()
    }

    fun disconnectVpn() {
        val c = client ?: return
        runCatching {
            val updated = c.disconnect()
            applyState(updated)
        }.onFailure {
            CoreController.log("[mozilla] отключение: ${it.message.orEmpty()}")
        }
    }

    fun activateAccount(context: Context, id: String): Result<MozillaState> =
        accountAction(context) { it.activateAccount(id) }

    fun removeAccount(context: Context, id: String): Result<MozillaState> =
        accountAction(context) { it.removeAccount(id) }

    fun setAccountEnabled(context: Context, id: String, enabled: Boolean): Result<MozillaState> =
        accountAction(context) { it.setAccountEnabled(id, enabled) }

    fun setAccountOrder(context: Context, ids: List<String>): Result<MozillaState> =
        accountAction(context) { it.setAccountOrder(ids) }

    fun refreshQuota(context: Context, id: String): Result<MozillaState> =
        accountAction(context) { it.refreshQuota(id) }

    fun signInStart(context: Context, email: String, password: String): Result<MozillaSignIn> =
        signInAction(context) { it.signInStart(email, password) }

    fun signInBrowser(context: Context, email: String, sessionToken: String): Result<MozillaSignIn> =
        signInAction(context) { it.signInBrowser(email, sessionToken) }

    fun signInStatus(context: Context, id: String): Result<MozillaSignIn> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val view = c.signInStatus(id)
            setUi { it.copy(signIn = view) }
            if (view.step == "done") runCatching { refreshWith(c) }
            view
        }.onFailure { setUi { st -> st.copy(error = errorText(it)) } }
    }

    fun signInAnswer(context: Context, id: String, answer: String): Result<MozillaSignIn> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val view = c.signInAnswer(id, answer)
            setUi { it.copy(signIn = view) }
            view
        }.onFailure { setUi { st -> st.copy(error = errorText(it)) } }
    }

    fun signInCancel(context: Context, id: String): Result<MozillaSignIn> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val view = c.signInCancel(id)
            setUi { it.copy(signIn = view) }
            view
        }.onFailure { setUi { st -> st.copy(error = errorText(it)) } }
    }

    fun stopEngine() {
        synchronized(processLock) {
            MozillaEngine.stop(launch)
            launch = null
            client = null
            setUi { it.copy(starting = false, ready = false) }
        }
    }

    fun buildPatch(settings: AppSettings): JSONObject {
        val server = settings.mozillaServer.trim()
        val country = if (server.isNotEmpty()) "" else settings.mozillaCountry.trim()
        val dns = JSONArray()
        settings.mozillaDnsServers.forEach { value ->
            val clean = value.trim()
            if (clean.isNotEmpty()) dns.put(clean)
        }
        return JSONObject()
            .put("transport", BaseModeCatalog.normalizeMozillaTransport(settings.mozillaTransport))
            .put("ip_version", BaseModeCatalog.normalizeMozillaIpVersion(settings.mozillaIpVersion))
            .put("country", country)
            .put("server", server)
            .put("upstream_connections", settings.mozillaUpstreamConnections.coerceIn(1, 16))
            .put("max_connections", settings.mozillaMaxConnections.coerceIn(0, 4096))
            .put("idle_sleep_minutes", settings.mozillaIdleSleepMinutes.coerceIn(0, 1440))
            .put("switch_threshold_percent", settings.mozillaSwitchThresholdPercent.coerceIn(1, 100).toDouble())
            .put("api_relay", settings.mozillaApiRelay.trim())
            .put("api_relay_enabled", settings.mozillaApiRelayEnabled)
            .put("api_relay_ech", BaseModeCatalog.normalizeMozillaEch(settings.mozillaApiRelayEch))
            .put("api_relay_ech_config", settings.mozillaApiRelayEchConfig.trim())
            .put("guardian_endpoint", settings.mozillaGuardianEndpoint.trim().ifBlank { "https://vpn.mozilla.org" })
            .put("hello_split", BaseModeCatalog.normalizeMozillaHelloSplit(settings.mozillaHelloSplit))
            .put("edge", settings.mozillaEdge.trim())
            .put("upstream_proxy", settings.mozillaUpstreamProxy.trim())
            .put("upstream_proxy_enabled", settings.mozillaUpstreamProxyEnabled)
            .put("upstream_proxy_type", BaseModeCatalog.normalizeMozillaProxyType(settings.mozillaUpstreamProxyType))
            .put("upstream_proxy_username", settings.mozillaUpstreamProxyUsername.trim())
            .put("upstream_proxy_password", settings.mozillaUpstreamProxyPassword)
            .put("dns_servers", dns)
            .put("dns_fallback_to_system", settings.mozillaDnsFallbackToSystem)
            .put("verbose", settings.mozillaVerbose)
    }

    private fun ensureProcess(app: Context): Result<MozillaClient> = synchronized(processLock) {
        val currentLaunch = launch
        val currentClient = client
        if (currentLaunch != null && currentClient != null && currentLaunch.process.isAlive) {
            return Result.success(currentClient)
        }
        MozillaEngine.stop(currentLaunch)
        launch = null
        client = null
        setUi { it.copy(starting = true, ready = false, error = "") }
        if (!MozillaEngine.available(app)) {
            val error = IllegalStateException("Mozilla: модуль не установлен")
            setUi { it.copy(starting = false, error = error.message.orEmpty()) }
            return Result.failure(error)
        }
        val (socksPort, apiPort) = MozillaEngine.reservePorts()
        val token = MozillaEngine.generateToken()
        val started = MozillaEngine.start(app, socksPort, apiPort, token) { line ->
            CoreController.log("[mozilla] ${line.trim().take(300)}")
        }.getOrElse { error ->
            setUi { it.copy(starting = false, error = error.message.orEmpty()) }
            return Result.failure(error)
        }
        val api = MozillaClient("http://127.0.0.1:$apiPort", token)
        val deadline = System.currentTimeMillis() + 12_000L
        var healthy = false
        while (System.currentTimeMillis() < deadline) {
            if (!started.process.isAlive) break
            if (api.health()) {
                healthy = true
                break
            }
            runCatching { Thread.sleep(120L) }
        }
        if (!healthy) {
            MozillaEngine.stop(started)
            val error = IllegalStateException("Mozilla: движок не запустился")
            setUi { it.copy(starting = false, ready = false, error = error.message.orEmpty()) }
            return Result.failure(error)
        }
        launch = started
        client = api
        setUi { it.copy(starting = false, ready = true, error = "") }
        Result.success(api)
    }

    private fun applyState(state: MozillaState) {
        setUi { it.copy(state = state, ready = true, error = "") }
    }

    private fun refreshWith(c: MozillaClient): MozillaState {
        val state = c.state()
        applyState(state)
        return state
    }

    private fun accountAction(context: Context, action: (MozillaClient) -> MozillaState): Result<MozillaState> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val state = action(c)
            applyState(state)
            state
        }.recordError()
    }

    private fun signInAction(context: Context, action: (MozillaClient) -> MozillaSignIn): Result<MozillaSignIn> {
        val app = context.applicationContext ?: context
        val c = ensureProcess(app).getOrElse { return Result.failure(it) }
        return runCatching {
            val view = action(c)
            setUi { it.copy(signIn = view, error = "") }
            view
        }.onFailure { setUi { st -> st.copy(error = errorText(it)) } }
    }

    private fun <T> Result<T>.recordError(): Result<T> = onFailure {
        setUi { st -> st.copy(error = errorText(it)) }
    }.onSuccess {
        setUi { st -> st.copy(error = "") }
    }

    private fun errorText(error: Throwable?): String =
        error?.message?.takeIf { it.isNotBlank() } ?: "ошибка запроса"

    private fun setUi(transform: (MozillaUiState) -> MozillaUiState) {
        synchronized(stateLock) {
            _state.value = transform(_state.value)
        }
    }
}
