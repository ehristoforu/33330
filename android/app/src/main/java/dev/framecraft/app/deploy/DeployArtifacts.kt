package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

data class Artifact(val bytes: ByteArray, val sha256: String)

object DeployArtifacts {
    private val http = OkHttpClient.Builder().callTimeout(6, TimeUnit.MINUTES).connectTimeout(30, TimeUnit.SECONDS).build()

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun download(ctx: Context, url: String, expectedSha: String, onProgress: (Int, String) -> Unit = { _, _ -> }): Artifact {
        val target = File(ctx.cacheDir, "deploy-" + expectedSha.take(24) + ".bin")
        if (target.exists()) {
            val bytes = target.readBytes()
            if (sha256(bytes) == expectedSha) return Artifact(bytes, expectedSha)
            target.delete()
        }
        onProgress(5, UiText.get(R.string.ui_zagruzka_ustanovschika))
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_zagruzit_ustanovschik_http, response.code))
            val body = response.body ?: throw IllegalStateException(UiText.get(R.string.ui_pustoy_otvet_zagruzki))
            val total = body.contentLength()
            val out = java.io.ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(65536)
                var read = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    read += n
                    if (read > 120_000_000L) throw IllegalStateException(UiText.get(R.string.ui_fayl_ustanovschika_slishkom_bolshoy))
                    out.write(buf, 0, n)
                    if (total > 0) onProgress((5 + read * 15 / total).toInt().coerceIn(5, 20), UiText.get(R.string.ui_zagruzka_ustanovschika))
                }
            }
            val bytes = out.toByteArray()
            val actual = sha256(bytes)
            if (actual != expectedSha) throw IllegalStateException(UiText.get(R.string.ui_kontrolnaya_summa_ustanovschika_ne_sovpala))
            target.writeBytes(bytes)
            return Artifact(bytes, actual)
        }
    }

    fun unzipEntry(bytes: ByteArray, name: String): ByteArray {
        val tmp = File.createTempFile("fc-zip-", ".apk")
        try {
            tmp.writeBytes(bytes)
            ZipFile(tmp).use { zip ->
                val item = zip.getEntry(name) ?: throw IllegalStateException(UiText.get(R.string.ui_v_ustanovschike_net_fayla, name))
                if (item.size !in 1..40_000_000L) throw IllegalStateException(UiText.get(R.string.ui_nekorrektnyy_razmer, name))
                return zip.getInputStream(item).use { it.readBytes() }
            }
        } finally {
            tmp.delete()
        }
    }

    fun gunzip(bytes: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }

    fun untar(bytes: ByteArray, prefix: String = "", wanted: Set<String> = emptySet()): Map<String, ByteArray> {
        val files = linkedMapOf<String, ByteArray>()
        val stream = DataInputStream(ByteArrayInputStream(bytes))
        val header = ByteArray(512)
        val discard = ByteArray(32768)
        while (true) {
            try {
                stream.readFully(header)
            } catch (_: java.io.EOFException) {
                break
            }
            if (header[0] == 0.toByte()) break
            var name = String(header, 0, 100, Charsets.US_ASCII).substringBefore('\u0000').removePrefix("./")
            if (prefix.isNotEmpty() && name.startsWith(prefix)) name = name.removePrefix(prefix)
            val size = tarSize(header)
            val kind = header[156].toInt().toChar()
            var remaining = (size + 511) / 512 * 512
            if ((kind == '0' || kind == '\u0000') && (wanted.isEmpty() || name in wanted)) {
                val data = ByteArray(size)
                stream.readFully(data)
                files[name] = data
                remaining -= size
                if (wanted.isNotEmpty() && files.keys.containsAll(wanted)) break
            }
            while (remaining > 0) {
                val n = minOf(remaining, discard.size)
                stream.readFully(discard, 0, n)
                remaining -= n
            }
        }
        return files
    }

    private fun tarSize(header: ByteArray): Int {
        val raw = String(header, 124, 12, Charsets.US_ASCII).trim { it == '\u0000' || it == ' ' }
        if (raw.isEmpty()) return 0
        return raw.toIntOrNull(8) ?: raw.toIntOrNull() ?: 0
    }

    fun parseOpenFluxResult(output: String): JSONObject {
        val line = output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("OPENFLUX_DEPLOY_RESULT ") }
            ?: throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_openflux_ne_vernul_rezultat))
        val obj = JSONObject()
        for (part in line.removePrefix("OPENFLUX_DEPLOY_RESULT ").split(' ')) {
            val at = part.indexOf('=')
            if (at > 0) obj.put(part.substring(0, at), part.substring(at + 1))
        }
        return obj
    }
}
