package dev.framecraft.app.update
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import dev.framecraft.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val prerelease: Boolean,
    val apkName: String,
    val apkUrl: String,
    val shaUrl: String,
    val publishedAt: String = "",
)

object AppUpdate {
    val REPO = BuildConfig.REPO
    val API = "https://api.github.com/repos/$REPO/releases/latest"
    val RELEASES_API = "https://api.github.com/repos/$REPO/releases?per_page=50"
    const val APK_NAME = "framecraft.apk"

    fun compareVersions(a: String, b: String): Int {
        val va = parseVersion(a) ?: return 0
        val vb = parseVersion(b) ?: return 0
        for (i in 0..2) {
            if (va[i] != vb[i]) return va[i].compareTo(vb[i])
        }
        return 0
    }

    fun isNewerVersion(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    fun parseVersion(raw: String): List<Int>? {
        val core = raw.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.size != 3) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    internal fun assetRank(name: String): Int? {
        if (!name.startsWith("framecraft") || !name.endsWith(".apk")) return null
        val base = name.removeSuffix(".apk").lowercase()
        return when {
            base.endsWith("-arm64-v8a") || base.endsWith("-arm64") || base.endsWith("-v8") -> 1
            base.endsWith("-armeabi-v7a") || base.endsWith("-armeabi") ||
                base.endsWith("-armv7") || base.endsWith("-v7") -> 2
            base.endsWith("-x86_64") || base.endsWith("-x86") -> 3
            else -> 0
        }
    }

    internal fun selectApk(apks: List<Pair<String, String>>): Pair<String, String>? =
        apks.mapNotNull { entry -> assetRank(entry.first)?.let { it to entry } }
            .minByOrNull { it.first }
            ?.second

    fun parseRelease(json: String): ReleaseInfo? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tag = o.optString("tag_name")
        val version = parseVersion(tag)?.joinToString(".") ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        val apks = ArrayList<Pair<String, String>>()
        var sha = ""
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            val url = a.optString("browser_download_url")
            when {
                assetRank(name) != null && url.isNotBlank() -> {
                    apks += name to url
                }
                name == "SHA256SUMS" -> sha = url
            }
        }
        val picked = selectApk(apks) ?: return null
        val apkName = picked.first
        val apk = picked.second
        val body = if (o.isNull("body")) "" else o.optString("body").takeUnless { it == "null" }.orEmpty()
        return ReleaseInfo(
            version = version,
            tag = tag,
            notes = body.trim(),
            prerelease = o.optBoolean("prerelease", false),
            apkName = apkName.ifBlank { APK_NAME },
            apkUrl = apk,
            shaUrl = sha,
            publishedAt = o.optString("published_at"),
        )
    }

    fun parseReleases(json: String): List<ReleaseInfo> {
        val arr = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ReleaseInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optBoolean("draft", false)) continue
            parseRelease(item.toString())?.let { out += it }
        }
        out.sortWith(Comparator { a, b -> compareVersions(b.version, a.version) })
        return out
    }

    fun parseChecksums(text: String, name: String = APK_NAME): String? =
        text.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it[1] == name }
            ?.get(0)

    fun fetchLatest(timeoutMs: Int = 15_000): Result<ReleaseInfo> = runCatching {
        val body = readText(API, timeoutMs)
        parseRelease(body) ?: throw IllegalStateException(UiText.get(R.string.ui_v_relize_net_apk))
    }

    fun fetchReleases(timeoutMs: Int = 15_000): Result<List<ReleaseInfo>> = runCatching {
        val body = readText(RELEASES_API, timeoutMs)
        parseReleases(body).ifEmpty { throw IllegalStateException(UiText.get(R.string.ui_v_relizah_net_apk)) }
    }

    fun fetchChecksum(info: ReleaseInfo, timeoutMs: Int = 8_000): String? {
        if (info.shaUrl.isBlank()) return null
        return runCatching { parseChecksums(readText(info.shaUrl, timeoutMs), info.apkName) }.getOrNull()
    }

    fun install(ctx: Context, apk: File) {
        verifySignature(ctx, apk)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }

    private fun verifySignature(ctx: Context, apk: File) {
        val pm = ctx.packageManager
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IllegalStateException(UiText.get(R.string.ui_apk_ne_chitaetsya))
        val self = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val a = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty()
        val b = self.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty()
        if (a.isEmpty() || a != b) throw IllegalStateException(UiText.get(R.string.ui_podpis_apk_ne_sovpadaet_s_ustanovlennoy))
    }

    internal fun readText(url: String, timeoutMs: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "FrameCraft-Android")
        conn.setRequestProperty(
            "Accept",
            if (url.contains("api.github.com")) "application/vnd.github+json" else "*/*",
        )
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
    }

    internal fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
