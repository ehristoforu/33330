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
)

object AppUpdate {
    const val REPO = "ehristoforu/33330"
    const val API = "https://api.github.com/repos/$REPO/releases/latest"
    const val APK_NAME = "framecraft.apk"

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val a = parseVersion(candidate) ?: return false
        val b = parseVersion(current) ?: return false
        for (i in 0..2) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }

    fun parseVersion(raw: String): List<Int>? {
        val core = raw.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.size != 3) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    fun parseRelease(json: String): ReleaseInfo? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tag = o.optString("tag_name")
        val version = parseVersion(tag)?.joinToString(".") ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        var apk = ""
        var apkName = ""
        var sha = ""
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            val url = a.optString("browser_download_url")
            when {
                name.startsWith("framecraft") && name.endsWith(".apk") -> {
                    apk = url
                    apkName = name
                }
                name == "SHA256SUMS" -> sha = url
            }
        }
        if (apk.isBlank()) return null
        val body = if (o.isNull("body")) "" else o.optString("body").takeUnless { it == "null" }.orEmpty()
        return ReleaseInfo(
            version = version,
            tag = tag,
            notes = body.trim(),
            prerelease = o.optBoolean("prerelease", false),
            apkName = apkName.ifBlank { APK_NAME },
            apkUrl = apk,
            shaUrl = sha,
        )
    }

    fun parseChecksums(text: String, name: String = APK_NAME): String? =
        text.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it[1] == name }
            ?.get(0)

    fun fetchLatest(timeoutMs: Int = 15_000): Result<ReleaseInfo> = runCatching {
        val conn = URL(API).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "FrameCraft-Android")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        val body = try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("GitHub HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
        parseRelease(body) ?: throw IllegalStateException("в релизе нет APK")
    }

    fun download(
        ctx: Context,
        info: ReleaseInfo,
        timeoutMs: Int = 60_000,
        onProgress: (Int) -> Unit = {},
    ): Result<File> = runCatching {
        val expected = if (info.shaUrl.isNotBlank()) {
            runCatching { readText(info.shaUrl, timeoutMs) }.getOrNull()?.let { parseChecksums(it, info.apkName) }
        } else {
            null
        }
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val out = File(dir, APK_NAME)
        val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "FrameCraft-Android")
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(((done * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            onProgress(100)
        } finally {
            conn.disconnect()
        }
        if (expected != null) {
            val actual = sha256(out)
            if (!actual.equals(expected, ignoreCase = true)) {
                out.delete()
                throw IllegalStateException("SHA-256 не совпал")
            }
        }
        out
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

    private fun readText(url: String, timeoutMs: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "FrameCraft-Android")
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(file: File): String {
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
