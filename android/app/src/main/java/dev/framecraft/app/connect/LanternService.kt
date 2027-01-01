package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object LanternService {
    private val lock = Any()
    private val _state = MutableStateFlow(LanternUiState())
    val state: StateFlow<LanternUiState> = _state

    fun refresh(context: Context): Result<LanternSnapshot> {
        update { it.copy(starting = true, error = "") }
        return runCatching {
            if (!LanternEngine.available(context)) error(UiText.get(R.string.ui_lantern_modul_ne_ustanovlen))
            if (!LanternEngine.ensureSidecar(context)) error("Lantern: ${LanternEngine.errorMessage()}")
            val json = LanternApi.serversSnapshot(4_000) ?: error(UiText.get(R.string.ui_lantern_spisok_serverov_nedostupen))
            val snapshot = LanternSnapshot.fromJson(json)
            update { it.copy(starting = false, error = "", snapshot = snapshot, connected = LanternEngine.isRunning) }
            snapshot
        }.onFailure { t ->
            update { it.copy(starting = false, error = t.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_oshibka_lantern)) }
        }
    }

    fun ping(context: Context): Result<LanternSnapshot> {
        update { it.copy(pinging = true, error = "") }
        return runCatching {
            if (!LanternEngine.available(context)) error(UiText.get(R.string.ui_lantern_modul_ne_ustanovlen))
            if (!LanternEngine.ensureSidecar(context)) error("Lantern: ${LanternEngine.errorMessage()}")
            val failure = LanternApi.refreshServerPings()
            if (failure != null) error("Lantern: $failure")
            val json = LanternApi.serversSnapshot(4_000) ?: error(UiText.get(R.string.ui_lantern_spisok_serverov_nedostupen))
            val snapshot = LanternSnapshot.fromJson(json)
            update { it.copy(pinging = false, error = "", snapshot = snapshot, connected = LanternEngine.isRunning) }
            snapshot
        }.onFailure { t ->
            update { it.copy(pinging = false, error = t.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_oshibka_proverki_00d53b)) }
        }
    }

    fun select(tag: String): Result<Unit> = runCatching {
        val failure = LanternApi.selectServer(tag)
        if (failure != null) error(failure)
    }

    fun applyPool(context: Context, pool: String): Result<Unit> = runCatching {
        val failure = LanternApi.switchServerPool(LanternCatalog.normalizePoolTag(pool))
        if (failure != null) error(failure)
        LanternEngine.resetIdleSidecar()
    }

    private fun update(transform: (LanternUiState) -> LanternUiState) {
        synchronized(lock) {
            _state.value = transform(_state.value)
        }
    }
}
