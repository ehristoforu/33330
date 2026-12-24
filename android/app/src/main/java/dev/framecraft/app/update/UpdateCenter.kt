package dev.framecraft.app.update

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

    private val _releases = MutableStateFlow<List<ReleaseInfo>>(emptyList())
    val releases: StateFlow<List<ReleaseInfo>> = _releases.asStateFlow()

    private val _selected = MutableStateFlow<ReleaseInfo?>(null)
    val selected: StateFlow<ReleaseInfo?> = _selected.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun restore(ctx: Context) {
        if (_selected.value != null) return
        val prefs = prefs(ctx)
        val version = prefs.getString(KEY_VERSION, "").orEmpty()
        val apkUrl = prefs.getString(KEY_APK_URL, "").orEmpty()
        if (version.isBlank() || apkUrl.isBlank()) return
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
    }

    fun applyReleases(ctx: Context, list: List<ReleaseInfo>, current: String) {
        _releases.value = list
        val existing = _selected.value
        val kept = existing?.let { sel -> list.firstOrNull { it.version == sel.version } }
        val picked = kept
            ?: list.firstOrNull { !it.prerelease && AppUpdate.isNewerVersion(it.version, current) }
            ?: list.firstOrNull { !it.prerelease }
            ?: list.firstOrNull()
        if (picked != null) select(ctx, picked)
    }

    fun refresh(ctx: Context, current: String) {
        if (_checking.value) return
        _checking.value = true
        _message.value = "Проверяю GitHub…"
        val appCtx = ctx.applicationContext
        scope.launch {
            try {
                AppUpdate.fetchReleases().onSuccess { list ->
                    applyReleases(appCtx, list, current)
                    val sel = _selected.value
                    _message.value = when {
                        sel == null -> "Релизы с APK не найдены"
                        AppUpdate.isNewerVersion(sel.version, current) -> "Доступна ${sel.version}"
                        else -> "Установлена последняя версия ($current)"
                    }
                }.onFailure { _message.value = "Ошибка проверки: ${it.message}" }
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
