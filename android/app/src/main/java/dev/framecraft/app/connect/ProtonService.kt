package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class ProtonUiState(
    val cache: ProtonCache? = null,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String = "",
)

object ProtonService {
    const val SESSION_MARGIN_MS = 5L * 60L * 1000L
    private val lock = Any()
    private val _state = MutableStateFlow(ProtonUiState())
    val state: StateFlow<ProtonUiState> = _state

    fun sync(context: Context) {
        val cache = ModeSecrets.loadProtonCache(context.applicationContext)
        _state.value = _state.value.copy(cache = cache, loaded = true)
    }

    fun refresh(context: Context): Result<ProtonCache> = synchronized(lock) {
        val app = context.applicationContext
        _state.value = _state.value.copy(refreshing = true, error = "")
        val result = runCatching { refreshLocked(app) }
        val current = _state.value
        _state.value = current.copy(
            cache = result.getOrNull() ?: current.cache,
            refreshing = false,
            loaded = true,
            error = result.exceptionOrNull()?.message.orEmpty(),
        )
        result
    }

    private fun refreshLocked(app: Context): ProtonCache {
        val session = ProtonClient.createSession().getOrThrow()
        val fetched = fetchServersWithRetry(session)
        val now = System.currentTimeMillis()
        val cache = ProtonCache(
            sessionJson = fetched.sessionJson,
            expiresAtMs = now + ProtonClient.SESSION_LIFETIME_MS,
            updatedAtMs = now,
            servers = fetched.servers,
        )
        ModeSecrets.clearProtonClientKey(app)
        ModeSecrets.saveProtonCache(app, cache)
        return cache
    }

    private fun fetchServersWithRetry(session: String): ProtonServersResponse {
        val first = ProtonClient.fetchServers(session)
        if (first.isSuccess) return first.getOrThrow()
        val error = first.exceptionOrNull()
        if (!ProtonClient.isAuth(error)) throw error ?: IllegalStateException("серверы недоступны")
        val second = ProtonClient.createSession().getOrThrow()
        return ProtonClient.fetchServers(second).getOrThrow()
    }

    fun ensureFresh(context: Context, marginMs: Long = SESSION_MARGIN_MS): Result<ProtonCache> {
        val app = context.applicationContext
        val cached = ModeSecrets.loadProtonCache(app)
        val now = System.currentTimeMillis()
        if (cached != null && cached.sessionValid(now, marginMs) && cached.servers.isNotEmpty()) {
            _state.value = _state.value.copy(cache = cached, loaded = true)
            return Result.success(cached)
        }
        return refresh(app)
    }

    fun ensureClientKey(context: Context): Result<ProtonClientKey> = synchronized(lock) {
        val app = context.applicationContext
        ModeSecrets.loadProtonClientKey(app)?.let { return Result.success(it) }
        val key = ProtonCrypto.generate()
        val registered = registerKeyLocked(app, key.pemPublicKey)
        if (registered.isSuccess || ProtonClient.isConflict(registered.exceptionOrNull())) {
            ModeSecrets.saveProtonClientKey(app, key)
            return Result.success(key)
        }
        Result.failure(registered.exceptionOrNull() ?: IllegalStateException("сертификат не получен"))
    }

    fun registerKey(context: Context, pemPublicKey: String): Result<ProtonCache> = synchronized(lock) {
        registerKeyLocked(context.applicationContext, pemPublicKey)
    }

    private fun registerKeyLocked(app: Context, pemPublicKey: String): Result<ProtonCache> {
        val first = ensureFresh(app)
        if (first.isFailure) return first
        val attempt = registerWith(app, first.getOrThrow(), pemPublicKey)
        if (attempt.isSuccess) return attempt
        if (!ProtonClient.isAuth(attempt.exceptionOrNull())) return attempt
        clearSessionLocked(app)
        val second = refresh(app)
        if (second.isFailure) return attempt
        return registerWith(app, second.getOrThrow(), pemPublicKey)
    }

    private fun clearSessionLocked(app: Context) {
        val cached = ModeSecrets.loadProtonCache(app) ?: return
        ModeSecrets.saveProtonCache(app, cached.copy(sessionJson = "", expiresAtMs = 0L))
    }

    private fun registerWith(context: Context, cache: ProtonCache, pemPublicKey: String): Result<ProtonCache> = runCatching {
        val response = ProtonClient.registerCertificate(cache.sessionJson, pemPublicKey).getOrThrow()
        val updated = cache.copy(sessionJson = response.sessionJson)
        ModeSecrets.saveProtonCache(context, updated)
        _state.value = _state.value.copy(cache = updated, loaded = true, error = "")
        updated
    }

    fun selectServer(cache: ProtonCache, settings: AppSettings): ProtonServer? {
        val wanted = settings.protonServerId.trim()
        if (wanted.isNotEmpty()) {
            cache.servers.firstOrNull { it.id == wanted }?.let { return it }
        }
        return cache.serversFor(settings.protonServerCountry).firstOrNull()
            ?: cache.serversFor("").firstOrNull()
    }
}
