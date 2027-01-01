package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.Profile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

internal fun CoreController.runDiagnosticsImpl(ctx: Context, rawProfile: Profile) {
    val store = FrameCraftStore(ctx)
    val cfg = store.load()
    val p = dev.framecraft.app.data.ProfileCompat.sanitize(store.effectiveProfile(rawProfile, cfg))
    val bin = File(ctx.applicationInfo.nativeLibraryDir, "libframecraft.so")
    if (!bin.exists()) {
        _diag.value = DiagResult(
            running = false,
            ok = false,
            summary = UiText.get(R.string.ui_libframecraft_so_ne_nayden),
            steps = listOf(DiagStep(UiText.get(R.string.ui_yadro), false, 0, UiText.get(R.string.ui_otsutstvuet_libframecraft_so))),
        )
        return
    }
    _diag.value = DiagResult(running = true, summary = UiText.get(R.string.ui_proverka_soedineniya))
    Thread {
        val steps = mutableListOf<DiagStep>()
        var allOk = false
        var summary = ""
        try {
            val args = buildCoreArgs(ctx, p, 9000, "info", diag = true)
            val pb = ProcessBuilder(args)
            pb.redirectErrorStream(true)
            pb.environment()["HOME"] = ctx.filesDir.absolutePath
            if (p.vkAccessToken.isNotBlank()) pb.environment()["FRAMECRAFT_VK_TOKEN"] = p.vkAccessToken
            if (p.maxToken.isNotBlank()) pb.environment()["FRAMECRAFT_MAX_TOKEN"] = p.maxToken
            val proc = pb.start()
            runCatching {
                proc.outputStream.bufferedWriter().use { w ->
                    w.write(p.server.password)
                    w.write("\n")
                    w.flush()
                }
            }
            val reader = BufferedReader(InputStreamReader(proc.inputStream))
            while (true) {
                val line = reader.readLine() ?: break
                log(line)
                if (line.startsWith("DIAG|")) {
                    val parts = line.split("|", limit = 5)
                    val stage = parts.getOrNull(1).orEmpty()
                    val status = parts.getOrNull(2).orEmpty()
                    val ms = parts.getOrNull(3)?.removeSuffix("ms")?.toLongOrNull() ?: 0L
                    val detail = parts.getOrNull(4).orEmpty()
                    when (stage) {
                        "carrier", "auth" -> {
                            val title = if (stage == "carrier") UiText.get(R.string.ui_provayder_i_kanal, p.carrier, p.provider) else UiText.get(R.string.ui_avtorizatsiya_na_servere)
                            val ok = status == "OK"
                            steps.add(DiagStep(title, ok, ms, detail))
                            _diag.value = DiagResult(running = true, steps = steps.toList())
                        }
                        "done" -> {
                            allOk = status == "OK"
                            summary = if (allOk) UiText.get(R.string.ui_soedinenie_polnostyu_rabotosposobno_ms, ms) else detail
                        }
                    }
                } else if (line.startsWith("ERR|")) {
                    summary = line.removePrefix("ERR|")
                }
            }
            val code = proc.waitFor()
            if (summary.isBlank()) {
                summary = if (code == 0) UiText.get(R.string.ui_diagnostika_zavershena) else UiText.get(R.string.ui_oshibka_diagnostiki_kod, code)
            }
            if (code == 0 && steps.isNotEmpty() && steps.all { it.ok }) allOk = true
        } catch (e: Exception) {
            summary = e.message ?: UiText.get(R.string.ui_oshibka_zapuska_diagnostiki)
        }
        _diag.value = DiagResult(
            running = false,
            steps = steps,
            summary = summary,
            ok = allOk,
        )
    }.start()
}
