package dev.framecraft.app.xray

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.data.FrameCraftStore

class XrayRefreshJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (XrayScheduler.FROZEN) return false
        val settings = runCatching { FrameCraftStore(applicationContext).load().settings }.getOrNull()
        if (settings == null || !settings.xrayAutoUpdate) return false
        if (settings.netMode != "ray" && settings.netMode != "xray") return false
        val wifi = runCatching { BaseSmartPicker.isWifi(applicationContext) }.getOrDefault(true)
        XrayScheduler.refreshRayAsync(applicationContext, settings, wifi, force = false) {
            Handler(Looper.getMainLooper()).post { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
