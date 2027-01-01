package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        val now = System.currentTimeMillis()
        val cached = ModeSecrets.loadProtonCache(app)
        val reusable = cached?.takeIf { it.sessionValid(now, SESSION_MARGIN_MS) }
        val session = reusable?.sessionJson ?: ProtonClient.createSession().getOrThrow()
        val fetched = fetchServersWithRetry(session)
        val expiresAtMs = if (reusable != null && fetched.sessionJson == reusable.sessionJson) {
            reusable.expiresAtMs
        } else {
            now + ProtonClient.SESSION_LIFETIME_MS
        }
        val cache = ProtonCache(
            sessionJson = fetched.sessionJson,
            expiresAtMs = expiresAtMs,
            updatedAtMs = now,
            servers = fetched.servers,
        )
        ModeSecrets.saveProtonCache(app, cache)
        return cache
    }

    private fun fetchServersWithRetry(session: String): ProtonServersResponse {
        val first = ProtonClient.fetchServers(session)
        if (first.isSuccess) return first.getOrThrow()
        val error = first.exceptionOrNull()
        if (!ProtonClient.isAuth(error)) throw error ?: IllegalStateException(UiText.get(R.string.ui_servery_ne_otvechayut))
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
        Result.failure(registered.exceptionOrNull() ?: IllegalStateException(UiText.get(R.string.ui_sertifikat_ne_poluchen)))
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

    private val failedServers = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val FAIL_MEMORY_MS = 10L * 60L * 1000L
    private const val SAME_COUNTRY_HEAD = 8

    fun markServerFailed(id: String) {
        if (id.isNotBlank()) failedServers[id] = System.currentTimeMillis() + FAIL_MEMORY_MS
    }

    fun markServerOk(id: String) {
        if (id.isNotBlank()) failedServers.remove(id)
    }

    fun serverCandidates(cache: ProtonCache, settings: AppSettings): List<ProtonServer> {
        val wanted = settings.protonServerId.trim()
        val pool = when {
            wanted.isNotEmpty() -> cache.servers.filter { it.id == wanted }.ifEmpty { cache.serversFor(settings.protonServerCountry) }
            else -> cache.serversFor(settings.protonServerCountry)
        }.ifEmpty { return emptyList() }
        val now = System.currentTimeMillis()
        fun ordered(list: List<ProtonServer>): List<ProtonServer> = list.sortedWith(
            compareBy<ProtonServer> {
                val until = failedServers[it.id] ?: 0L
                if (until > now) 1 else 0
            }.thenBy { it.load }.thenBy { it.name.lowercase() },
        )
        if (wanted.isNotEmpty() || settings.protonServerCountry.isNotBlank()) return ordered(pool)
        val sorted = ordered(pool)
        val firstCountry = sorted.firstOrNull()?.exitCountry.orEmpty()
        if (firstCountry.isBlank()) return sorted
        val head = sorted.filter {
            it.exitCountry == firstCountry && (failedServers[it.id] ?: 0L) <= now
        }.take(SAME_COUNTRY_HEAD)
        val headIds = head.map { it.id }.toSet()
        return head + ordered(pool.filter { it.id !in headIds })
    }
}
