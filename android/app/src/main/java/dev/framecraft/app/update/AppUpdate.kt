package dev.framecraft.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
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
    const val REPO = "ehristoforu/33330"
    const val API = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_API = "https://api.github.com/repos/$REPO/releases?per_page=50"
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

    fun deviceAbis(): List<String> = runCatching {
        android.os.Build.SUPPORTED_ABIS?.toList().orEmpty()
    }.getOrDefault(emptyList()).filter { it.isNotBlank() }

    fun canonicalAbi(raw: String): String? = when (raw.trim().lowercase()) {
        "arm64-v8a", "arm64", "arm64_v8a", "aarch64", "v8", "armv8" -> "arm64-v8a"
        "armeabi-v7a", "armeabi", "armeabi_v7a", "armv7", "armv7a", "v7", "arm" -> "armeabi-v7a"
        "x86_64", "x64", "amd64", "x86", "i386", "i686" -> "x86_64"
        else -> null
    }

    internal fun assetAbi(name: String): String? {
        val base = name.substringBeforeLast('.').lowercase()
        return when {
            base.endsWith("-arm64-v8a") || base.endsWith("-arm64") || base.endsWith("-v8") -> "arm64-v8a"
            base.endsWith("-armeabi-v7a") || base.endsWith("-armeabi") || base.endsWith("-armv7") ||
                base.endsWith("-v7") -> "armeabi-v7a"
            base.endsWith("-x86_64") || base.endsWith("-x86") -> "x86_64"
            else -> null
        }
    }

    internal fun selectApk(apks: List<Pair<String, String>>, abis: List<String>): Pair<String, String>? {
        if (apks.isEmpty()) return null
        for (abi in abis) {
            val target = canonicalAbi(abi) ?: continue
            apks.firstOrNull { assetAbi(it.first) == target }?.let { return it }
        }
        return apks.firstOrNull { assetAbi(it.first) == null } ?: apks.first()
    }

    fun parseRelease(json: String, abis: List<String> = emptyList()): ReleaseInfo? {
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
                name.startsWith("framecraft") && name.endsWith(".apk") && url.isNotBlank() -> {
                    apks += name to url
                }
                name == "SHA256SUMS" -> sha = url
            }
        }
        val picked = selectApk(apks, abis) ?: return null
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

    fun parseReleases(json: String, abis: List<String> = emptyList()): List<ReleaseInfo> {
        val arr = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ReleaseInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optBoolean("draft", false)) continue
            parseRelease(item.toString(), abis)?.let { out += it }
        }
        out.sortWith(Comparator { a, b -> compareVersions(b.version, a.version) })
        return out
    }

    fun parseChecksums(text: String, name: String = APK_NAME): String? =
        text.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it[1] == name }
            ?.get(0)

    fun fetchLatest(timeoutMs: Int = 15_000, abis: List<String> = deviceAbis()): Result<ReleaseInfo> = runCatching {
        val body = readText(API, timeoutMs)
        parseRelease(body, abis) ?: throw IllegalStateException("в релизе нет APK")
    }

    fun fetchReleases(timeoutMs: Int = 15_000, abis: List<String> = deviceAbis()): Result<List<ReleaseInfo>> = runCatching {
        val body = readText(RELEASES_API, timeoutMs)
        parseReleases(body, abis).ifEmpty { throw IllegalStateException("в релизах нет APK") }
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
            ?: throw IllegalStateException("APK не читается")
        val self = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val a = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty()
        val b = self.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty()
        if (a.isEmpty() || a != b) throw IllegalStateException("Подпись APK не совпадает с установленной")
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
