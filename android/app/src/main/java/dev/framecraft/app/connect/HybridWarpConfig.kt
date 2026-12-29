package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.data.AppSettings
import java.io.File

object HybridWarpConfig {
    fun file(context: Context): File =
        File(File(context.noBackupFilesDir, "modes").apply { mkdirs() }, "hybrid-warp.json")

    fun args(settings: AppSettings, file: File): List<String> {
        val args = mutableListOf("--warp-config", file.absolutePath)
        if (settings.hybridYoutubeWarp) args += "--warp-youtube"
        if (settings.hybridSplitDomains.isNotBlank()) args += listOf("--warp-split-domains", settings.hybridSplitDomains)
        if (settings.hybridBypassDomains.isNotBlank()) args += listOf("--warp-bypass-domains", settings.hybridBypassDomains)
        return args
    }

    fun write(context: Context, settings: AppSettings, identity: WarpIdentity): Boolean {
        val target = file(context)
        val custom = ModeSecrets.loadAwgConfig(context)
        val payload = DirectModeConfigBuilder.build(
            identity,
            custom,
            settings,
            BaseModeCatalog.AUTOWARP,
            WarpEndpoints.load(context),
            ModeSecrets.loadWarpScanProfile(context),
        )
            .put("networkKey", runCatching {
                dev.framecraft.app.base.autopilot.AutopilotAnalyzer.networkKey(context, !dev.framecraft.app.base.BaseSmartPicker.isWifi(context))
            }.getOrDefault("default"))
            .put("phaseCachePath", File(context.filesDir, "warp_phase_cache.json").absolutePath)
            .toString()
        val tmp = File(target.parentFile, target.name + ".tmp")
        return runCatching {
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }
}
