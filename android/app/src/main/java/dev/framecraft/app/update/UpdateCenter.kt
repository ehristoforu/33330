package dev.framecraft.app.update
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object UpdateCenter {
    private const val PREFS = "framecraft_update_selection"
    private const val KEY_VERSION = "version"
    private const val KEY_TAG = "tag"
    private const val KEY_NOTES = "notes"
    private const val KEY_PRERELEASE = "prerelease"
    private const val KEY_APK_NAME = "apk_name"
    private const val KEY_APK_URL = "apk_url"
    private const val KEY_SHA_URL = "sha_url"
    private const val KEY_PUBLISHED = "published_at"
    private const val FRESH_MS = 60_000L

    private val _releases = MutableStateFlow<List<ReleaseInfo>>(emptyList())
    val releases: StateFlow<List<ReleaseInfo>> = _releases.asStateFlow()

    private val _selected = MutableStateFlow<ReleaseInfo?>(null)
    val selected: StateFlow<ReleaseInfo?> = _selected.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _error = MutableStateFlow("")
    val error: StateFlow<String> = _error.asStateFlow()

    private val _lastCheckedAt = MutableStateFlow(0L)
    val lastCheckedAt: StateFlow<Long> = _lastCheckedAt.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun restore(ctx: Context, current: String = "") {
        if (_selected.value != null) return
        val prefs = prefs(ctx)
        val version = prefs.getString(KEY_VERSION, "").orEmpty()
        val apkUrl = prefs.getString(KEY_APK_URL, "").orEmpty()
        if (version.isBlank() || apkUrl.isBlank()) return
        if (current.isNotBlank() && !AppUpdate.isNewerVersion(version, current)) {
            prefs.edit().clear().apply()
            return
        }
        _selected.value = ReleaseInfo(
            version = version,
            tag = prefs.getString(KEY_TAG, "").orEmpty(),
            notes = prefs.getString(KEY_NOTES, "").orEmpty(),
            prerelease = prefs.getBoolean(KEY_PRERELEASE, false),
            apkName = prefs.getString(KEY_APK_NAME, "").orEmpty().ifBlank { AppUpdate.APK_NAME },
            apkUrl = apkUrl,
            shaUrl = prefs.getString(KEY_SHA_URL, "").orEmpty(),
            publishedAt = prefs.getString(KEY_PUBLISHED, "").orEmpty(),
        )
    }

    fun select(ctx: Context, info: ReleaseInfo) {
        _selected.value = info
        prefs(ctx).edit()
            .putString(KEY_VERSION, info.version)
            .putString(KEY_TAG, info.tag)
            .putString(KEY_NOTES, info.notes)
            .putBoolean(KEY_PRERELEASE, info.prerelease)
            .putString(KEY_APK_NAME, info.apkName)
            .putString(KEY_APK_URL, info.apkUrl)
            .putString(KEY_SHA_URL, info.shaUrl)
            .putString(KEY_PUBLISHED, info.publishedAt)
            .apply()
        val download = UpdateDownloader.state.value
        if (download.phase != UpdatePhase.IDLE && download.release?.apkUrl != info.apkUrl) {
            UpdateDownloader.cancel(ctx)
        }
    }

    fun applyReleases(ctx: Context, list: List<ReleaseInfo>, current: String) {
        val sorted = list.sortedWith(Comparator { a, b -> AppUpdate.compareVersions(b.version, a.version) })
        _releases.value = sorted
        val existing = _selected.value?.let { sel -> sorted.firstOrNull { it.version == sel.version } }
        val existingUsable = existing?.takeIf { AppUpdate.isNewerVersion(it.version, current) }
        val preferred = sorted.firstOrNull { !it.prerelease && AppUpdate.isNewerVersion(it.version, current) }
        val picked = when {
            preferred != null && existingUsable != null && !AppUpdate.isNewerVersion(preferred.version, existingUsable.version) -> existingUsable
            preferred != null -> preferred
            existingUsable != null -> existingUsable
            else -> sorted.firstOrNull { !it.prerelease } ?: sorted.firstOrNull()
        }
        if (picked != null) {
            select(ctx, picked)
        } else {
            _selected.value = null
            prefs(ctx).edit().clear().apply()
        }
    }

    fun ensureFresh(ctx: Context, current: String) {
        val fresh = _releases.value.isNotEmpty() && System.currentTimeMillis() - _lastCheckedAt.value < FRESH_MS
        if (!fresh) refresh(ctx, current)
    }

    fun refresh(ctx: Context, current: String) {
        if (_checking.value) return
        _checking.value = true
        _error.value = ""
        _message.value = UiText.get(R.string.ui_proveryayu_obnovleniya)
        val appCtx = ctx.applicationContext
        scope.launch {
            try {
                AppUpdate.fetchReleases().onSuccess { list ->
                    applyReleases(appCtx, list, current)
                    _lastCheckedAt.value = System.currentTimeMillis()
                    val sel = _selected.value
                    _message.value = when {
                        sel == null -> UiText.get(R.string.ui_relizy_s_apk_ne_naydeny)
                        AppUpdate.isNewerVersion(sel.version, current) -> UiText.get(R.string.ui_est_obnovlenie_318063, sel.version)
                        else -> UiText.get(R.string.ui_ustanovlena_poslednyaya_versiya)
                    }
                }.onFailure {
                    _error.value = it.message?.takeIf { msg -> msg.isNotBlank() } ?: UiText.get(R.string.ui_net_soedineniya)
                    _message.value = ""
                }
            } finally {
                _checking.value = false
            }
        }
    }

    fun setMessage(text: String) {
        _message.value = text
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
