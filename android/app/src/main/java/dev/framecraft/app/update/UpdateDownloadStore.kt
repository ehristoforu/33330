package dev.framecraft.app.update

import android.content.Context
import android.content.SharedPreferences
import java.io.File

internal object UpdateDownloadStore {
    private const val PREFS = "framecraft_update_download"
    private const val KEY_VERSION = "version"
    private const val KEY_TAG = "tag"
    private const val KEY_NOTES = "notes"
    private const val KEY_PRERELEASE = "prerelease"
    private const val KEY_APK_NAME = "apk_name"
    private const val KEY_APK_URL = "apk_url"
    private const val KEY_SHA_URL = "sha_url"
    private const val KEY_PUBLISHED = "published_at"
    private const val KEY_PHASE = "phase"
    private const val KEY_TOTAL = "total"
    private const val KEY_ERROR = "error"

    fun directory(ctx: Context): File = File(ctx.applicationContext.cacheDir, "update").apply { mkdirs() }

    fun partFile(ctx: Context, release: ReleaseInfo): File =
        File(directory(ctx), release.apkName + ".part")

    fun finalFile(ctx: Context, release: ReleaseInfo): File =
        File(directory(ctx), release.apkName)

    fun cleanup(ctx: Context) {
        directory(ctx).listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".part") || file.name.endsWith(".apk"))) {
                runCatching { file.delete() }
            }
        }
    }

    fun restore(ctx: Context): UpdateDownloadState? {
        val prefs = prefs(ctx)
        val release = loadRelease(prefs) ?: return null
        val phase = runCatching { UpdatePhase.valueOf(prefs.getString(KEY_PHASE, "").orEmpty()) }
            .getOrDefault(UpdatePhase.PAUSED)
        val part = partFile(ctx, release)
        val finalFile = finalFile(ctx, release)
        val total = prefs.getLong(KEY_TOTAL, 0L)
        val savedError = prefs.getString(KEY_ERROR, "").orEmpty()
        return when {
            phase == UpdatePhase.READY && finalFile.isFile ->
                UpdateDownloadState(UpdatePhase.READY, release, finalFile.length(), finalFile.length(), "", finalFile.absolutePath)
            part.isFile && part.length() > 0L ->
                UpdateDownloadState(UpdatePhase.PAUSED, release, part.length(), total, savedError, "")
            phase == UpdatePhase.FAILED ->
                UpdateDownloadState(UpdatePhase.FAILED, release, 0L, total, savedError, "")
            else -> null
        }
    }

    fun persist(ctx: Context, release: ReleaseInfo, phase: UpdatePhase, total: Long, error: String) {
        prefs(ctx).edit()
            .putString(KEY_VERSION, release.version)
            .putString(KEY_TAG, release.tag)
            .putString(KEY_NOTES, release.notes)
            .putBoolean(KEY_PRERELEASE, release.prerelease)
            .putString(KEY_APK_NAME, release.apkName)
            .putString(KEY_APK_URL, release.apkUrl)
            .putString(KEY_SHA_URL, release.shaUrl)
            .putString(KEY_PUBLISHED, release.publishedAt)
            .putString(KEY_PHASE, phase.name)
            .putLong(KEY_TOTAL, total)
            .putString(KEY_ERROR, error)
            .apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    private fun loadRelease(prefs: SharedPreferences): ReleaseInfo? {
        val version = prefs.getString(KEY_VERSION, "").orEmpty()
        val apkUrl = prefs.getString(KEY_APK_URL, "").orEmpty()
        if (version.isBlank() || apkUrl.isBlank()) return null
        return ReleaseInfo(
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

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
