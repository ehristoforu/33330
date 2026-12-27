package dev.framecraft.app.xray

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper
import dev.framecraft.app.data.FrameCraftStore

class XrayRefreshJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (XrayScheduler.FROZEN) return false
        val settings = runCatching { FrameCraftStore(applicationContext).load().settings }.getOrNull()
        if (settings == null || !settings.xrayAutoUpdate) {
            return false
        }
        val groups = if (settings.xrayMode == XrayCatalog.MODE_WIFI) {
            setOf(XrayCatalog.GROUP_WIFI)
        } else if (settings.xrayMode == XrayCatalog.MODE_LTE) {
            setOf(XrayCatalog.GROUP_LTE)
        } else {
            setOf(XrayCatalog.GROUP_WIFI, XrayCatalog.GROUP_LTE)
        }
        XrayScheduler.refreshAsync(applicationContext, groups, settings.xrayYandexProxy) {
            Handler(Looper.getMainLooper()).post { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
